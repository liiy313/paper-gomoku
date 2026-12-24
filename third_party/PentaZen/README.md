<h1 align="center">
  <img src="docs/images/pentazen.svg" width="100%" alt="PentaZen · 五子棋与连珠引擎">
</h1>

<p align="center">
  <strong>简体中文</strong> · <a href="README.en.md">English</a>
</p>

**PentaZen** 是用 C++17 编写的五子棋与连珠引擎。它用棋形表做增量估值，通过 PVS 搜索、迭代加深和连续冲四搜索（VCF）选择落点，并用后着缩减（LMR）和后着剪枝（LMP）控制搜索量。

[引擎原理](#引擎原理) · [和它下棋](#和它下棋) · [从源码构建](#从源码构建)

## Gomocup 排名

| 组别 | [2020](https://gomocup.org/results/gomocup-result-2020/) | [2021](https://gomocup.org/results/gomocup-result-2021/) |
| :--- | :---: | :---: |
| Freestyle | 第 4 | 第 7 |
| Standard | 第 3 | 第 5 |
| Renju | 第 3 | 第 5 |

## 引擎原理

### 局面估值与增量更新

下图是 15 路 Freestyle 的局部。黑棋落在红圈处，横向连成活三，同时截断了白棋的纵线。引擎查[棋形表](src/pattern/line.cpp)，减去旧棋形的分值，再加上新棋形的分值。每次只需[更新穿过落点的四条线](src/board.cpp#L305-L351)。

<p align="center">
  <img src="docs/images/evaluation.svg" width="600" alt="黑棋在中央落子，绿色标出需要更新的四条线。白方分差从 0 变为 −410，取平均得到 −205。">
</p>

[估值函数](src/board.h#L290-L293)从当前行棋方的视角打分。现在轮到白棋，落子前后的分差都按「白分 − 黑分」计算，再取平均。冲四和活三在估值时[各计 364 分](src/type.h#L98-L112)。[着法排序](src/movegen.cpp#L34-L52)另用一套权重，兼顾进攻和防守。

### 主变搜索（PVS）

搜索中双方最佳应手组成的路线称为主变。PentaZen [逐轮加深搜索](src/search.cpp#L236-L337)，优先尝试上一轮主变的第一手。在 [Alpha-Beta 搜索](src/search.cpp#L339-L584)中，分数超过 α 才能改进当前选择，达到 β 就可以停止搜索这一分支。

1. **判定胜负与禁手。** 到达预定深度时，若估值低于 β 且己方有眠三，就用[连续冲四搜索（VCF）](src/search.cpp#L586-L677)沿着冲四和必挡的应手寻找胜法。找不到就返回静态估值。
2. **查表与剪枝。** 先查[置换表](src/search.cpp#L420-L444)，复用已算过的结果。浅层估值加上余量仍不超过 α，就把深度降到 0，保留 VCF 检查（Razoring）。减去余量仍达到 β，则直接返回估值（Futility Pruning）。必须挡四时[跳过这两项剪枝](src/search.cpp#L446-L460)。
3. **筛选着法。** [后着剪枝（LMP）](src/search.cpp#L481-L500)根据剩余深度和局面是否平静，限制尝试的着法数量。必须挡四时延长一层，让这步被迫应手不消耗搜索深度。
4. **试探与复搜。** 在主变节点，首着用完整窗口搜索，后续着法先用零窗口 `[α, α+1]` 试探能否超过 α。[后着缩减（LMR）](src/search.cpp#L508-L528)还会降低靠后着法的试探深度。若减深后得分超过 α，就恢复深度复查。若分数仍在 α 与 β 之间，再用完整窗口求值。

<p align="center">
  <img src="docs/images/pvs.svg" width="600" alt="同一手棋的三次搜索示意。虚线表示本次省去的分支。减深试探超过 α 后恢复深度，若得分仍在 α 与 β 之间，再用完整窗口复搜。">
</p>

图中虚线表示本次搜索省去的分支。在主变的较深层发现必胜时，引擎会[放宽候选数量限制，核实胜法](src/search.cpp#L530-L537)。搜索结果随后写回置换表。

## 和它下棋

在 [Gomocup 下载页](https://gomocup.org/download-gomoku-ai/)找到 **PENTAZEN 2021**，解压后用 [Piskvork](https://gomocup.org/download-gomocup-manager/) 加载其中的引擎程序。棋盘大小要和版本匹配。

| 版本 | 棋盘 | 规则与 `INFO rule` 参数 |
| --- | --- | --- |
| `PENTAZEN21.15` | 15×15 | Freestyle `0`、Standard `1`、Renju `4` |
| `PENTAZEN21.20` | 20×20 | Freestyle `0` |

也可以直接启动 15 路程序，在终端输入以下三行，让它执黑先走。

```text
START 15
INFO rule 1
BEGIN
```

引擎会回复 `OK`，输出搜索信息，最后走在棋盘中央 `7,7`。输入 `END` 退出。

## 从源码构建

在 Windows 上准备 PowerShell 7 和 [MinGW-w64](https://www.msys2.org/) 的 `g++`。在仓库根目录执行以下命令，先生成 Freestyle 和 Standard 的棋形表，再把它们编进 15 路引擎。所有产物都在 `bin` 目录。

```powershell
New-Item -ItemType Directory -Force bin | Out-Null
$generator = Get-Content -Raw src/pattern/main.cpp
$rules = @{ f = 'FREESTYLE'; s = 'STANDARD' }
foreach ($key in $rules.Keys) {
    $generator.Replace('TARGET_RULE', $rules[$key]) |
        g++ -std=c++17 -O2 -include cstdint -Isrc/pattern src/pattern/line.cpp -x c++ - -o bin/pattern.exe
    if ($LASTEXITCODE) { throw "Generator build failed" }
    .\bin\pattern.exe > "bin/pattern_15$key.h"
}
g++ -std=c++17 -O3 -DNDEBUG -static -Ibin -include cstdint src/*.cpp -o bin/pbrain-PentaZen.exe
```

运行 `.\bin\pbrain-PentaZen.exe` 即可。棋形表已内置，单独复制这个程序也能使用。

## 许可证

本项目的原创部分采用 [MIT 许可证](LICENSE)。第三方代码保留原许可。

线程管理、内存分配和局面缓存的部分实现来自 [Stockfish](https://github.com/official-stockfish/Stockfish/tree/sf_13)（© 2004–2021 The Stockfish developers）。分发完整引擎时还须遵守 [GPL v3 或更高版本](LICENSES/GPL-3.0.txt)。

测试工具部分来自 [GomocupJudge](https://github.com/Gomocup/GomocupJudge/tree/0e6e3eaa108b015620706b722de993b659f9e97f/client)，其中 [禁手判断](test/check_forbid.py) 按 GPL v3 或更高版本授权。
