<h1 align="center">
  <img src="docs/images/pentazen.svg" width="100%" alt="PentaZen · Gomoku and Renju engine">
</h1>

<p align="center">
  <a href="README.md">简体中文</a> · <strong>English</strong>
</p>

**PentaZen** is a C++17 engine for Gomoku and Renju. It evaluates patterns incrementally and combines principal variation search (PVS) with iterative deepening. Late move reductions (LMR) and late move pruning (LMP) save time for promising moves. VCF search looks for forced wins through consecutive fours.

[How it works](#how-it-works) · [Play](#play-against-pentazen) · [Build from source](#build-from-source)

## Gomocup standings

| League | [2020](https://gomocup.org/results/gomocup-result-2020/) | [2021](https://gomocup.org/results/gomocup-result-2021/) |
| :--- | :---: | :---: |
| Freestyle | 4th | 7th |
| Standard | 3rd | 5th |
| Renju | 3rd | 5th |

## How it works

### Incremental evaluation

Black plays in the red circle on this 15×15 Freestyle board, creating a horizontal open three and cutting off White’s vertical threat. PentaZen updates only the [four lines through the move](src/board.cpp#L305-L351). It uses a [pattern table](src/pattern/line.cpp) to subtract the old scores and add the new ones.

<p align="center">
  <img src="docs/images/evaluation.en.svg" width="600" alt="Black plays in the center. The four green lines change. White’s lead drops from 0 to −410, giving an average of −205.">
</p>

The [evaluation function](src/board.h#L290-L293) scores the position for the side to move. White is next, so it averages White’s lead before and after Black’s move. A closed four and an open three are [worth 364 points each](src/type.h#L98-L112). [Move ordering](src/movegen.cpp#L34-L52) uses a separate set of weights for attack and defense.

### Principal variation search (PVS)

The principal variation is the line of play the engine expects if both sides play their best moves. As the [search deepens](src/search.cpp#L236-L337), each iteration tries the previous iteration’s best move first. In [alpha-beta search](src/search.cpp#L339-L584), a score above α improves the current choice. A score at or above β ends the search of that branch.

1. **Check for wins, draws and forbidden moves.** At the depth limit, if the evaluation is below β and the side to move has a closed three, [VCF search](src/search.cpp#L586-L677) follows a sequence of fours and forced blocks. If it finds no win, the engine returns the static evaluation.
2. **Reuse results and prune.** The [transposition table](src/search.cpp#L420-L444) stores results for positions already searched. At shallow depths, if the evaluation plus a margin is still at or below α, razoring cuts the depth to zero while keeping the VCF check. If the evaluation minus the margin reaches β, futility pruning returns the score early. A forced block [bypasses both shortcuts](src/search.cpp#L446-L460).
3. **Filter moves.** [Late move pruning](src/search.cpp#L481-L500) limits how many moves the engine tries based on the remaining depth and immediate threats. A forced block gets a one-ply extension, preserving the depth left to search.
4. **Probe and re-search.** At a principal variation node, the first move gets a full-window search. Later moves get a narrow probe with the window `[α, α+1]`. [Late move reductions](src/search.cpp#L508-L528) let the engine try lower-ranked moves at a reduced depth. A score above α earns a second probe at full depth. If the result still falls between α and β, the engine searches again with the full window.

<p align="center">
  <img src="docs/images/pvs.en.svg" width="600" alt="Three searches of one move. A reduced-depth probe beats α, so the engine restores full depth. A result between α and β triggers a full-window search.">
</p>

Dashed lines show branches skipped on each pass. When the engine finds a forced win deeper in the principal variation, it [checks again with less pruning](src/search.cpp#L530-L537). It then stores the result in the transposition table.

## Play against PentaZen

Find **PENTAZEN 2021** on the [Gomocup downloads page](https://gomocup.org/download-gomoku-ai/). Extract the archive and load the engine in [Piskvork](https://gomocup.org/download-gomocup-manager/). Choose the build that matches your board.

| Build | Board | Rules and `INFO rule` values |
| --- | --- | --- |
| `PENTAZEN21.15` | 15×15 | Freestyle `0`, Standard `1`, Renju `4` |
| `PENTAZEN21.20` | 20×20 | Freestyle `0` |

To try the 15×15 engine in a terminal, start the executable and enter these lines to have it play Black.

```text
START 15
INFO rule 1
BEGIN
```

The engine replies with `OK`, prints search information and plays `7,7` in the center. Enter `END` to quit.

## Build from source

On Windows, use PowerShell 7 and `g++` from [MinGW-w64](https://www.msys2.org/). Run these commands from the repository root to generate the Freestyle and Standard pattern tables and compile them into the 15×15 engine. All build output goes into `bin`.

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

Run `.\bin\pbrain-PentaZen.exe`. The executable includes the pattern tables, so you can copy it to another folder and run it on its own.

## License

Original work in this project is available under the [MIT License](LICENSE). Third-party code retains its original license terms.

Parts of the threading, memory allocation and transposition table code come from [Stockfish](https://github.com/official-stockfish/Stockfish/tree/sf_13) (© 2004–2021 The Stockfish developers). Distribution of the complete engine must also comply with [GPL v3 or later](LICENSES/GPL-3.0.txt).

Parts of the test tools come from [GomocupJudge](https://github.com/Gomocup/GomocupJudge/tree/0e6e3eaa108b015620706b722de993b659f9e97f/client). The [forbidden move checker](test/check_forbid.py) is licensed under GPL v3 or later.
