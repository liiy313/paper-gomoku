# Third-party sources / build notes (Paper Gomoku AI 5.0.6)

All sources below are included in this directory so the delivered APK can be
rebuilt or audited offline. No network service is used by the app at runtime.

The files under `third_party/` are unmodified upstream source snapshots except
where noted below; see `THIRD_PARTY_NOTICES.md` and `licenses/` for attribution,
license texts and the corresponding-source statement for GPL components.

| Component | Upstream | Commit | License |
|---|---|---|---|
| Rapfi 0.44.01 | https://github.com/dhbloo/rapfi | 1387d1131219 | GPL-3.0 |
| PentaZen 0.4.18 | https://github.com/sun-yuliang/PentaZen | ea2c584a53aaca84b1a86e7604cec5bffaa949e8 | MIT + GPL-3.0 (Stockfish-derived parts) |
| blupig-gomoku | https://github.com/yunzhu-li/blupig-gomoku | 43e64d56ab40779b3f66d715777679aedb25284c | GPL-3.0 |
| llama.cpp | https://github.com/ggml-org/llama.cpp | 2335c5adfb85b206ee86e72d1f9a94ebae9241e7 | MIT |

## Documentation-only path hygiene
`third_party/llama.cpp/tools/server/README.md` contains one upstream example
request body whose `cwd` example was rewritten as `/path/to/models` to keep
the repository free of personal-home paths. No upstream source, build file
or runtime code was changed.

## PentaZen x64 test build
1. Generate Freestyle + Standard 15×15 pattern tables (per upstream README):
   replace `TARGET_RULE` in `src/pattern/main.cpp` with `FREESTYLE` / `STANDARD`,
   compile with `src/pattern/line.cpp`, run generator, save as
   `bin/pattern_15f.h` and `bin/pattern_15s.h`.
2. Compile:
   `g++ -std=c++17 -O3 -DNDEBUG -pthread -Ibin -include cstdint src/*.cpp -o pbrain-PentaZen15`
3. Android ARM64 build: same sources with NDK clang++ targeting aarch64-linux-android26,
   `-DBOARD_SIDE_EQUALS_15` (defined in `src/type.h`), PIE, 16 KB max page size, static libc++.

## blupig-gomoku x64 test build
`cmake -S . -B build -DCMAKE_BUILD_TYPE=Release && cmake --build build -j2`
→ `build/gomoku` (renamed to `pbrain-blupig` in test runs).
Android ARM64 build uses the same source with NDK clang++/CMake, PIE, 16 KB alignment.

## llama.cpp x64 test build (used only for host validation of local models)
```
cmake -S llama.cpp -B build-llama-x64 -G Ninja -DCMAKE_BUILD_TYPE=Release \
  -DLLAMA_BUILD_TESTS=OFF -DLLAMA_BUILD_SERVER=ON -DLLAMA_BUILD_APP=OFF \
  -DGGML_NATIVE=ON -DLLAMA_CURL=OFF
cmake --build build-llama-x64 --target llama-cli -j2
```
Android bundle (libllama-cli.so) is built as a standalone PIE arm64 executable
with NDK clang++, static libc++, CPU-only ggml backend, and 16 KB page alignment;
the app launches it as a subprocess only when the user runs a local model.

## PentaZen / blupig protocol boundary facts verified by tests
- PentaZen is only used on 15×15 with standard alternating turn for the side to
  move; every other size/rectangle is skipped with a truthful reason in UI.
- blupig accepts 15..20 square boards and arbitrary black/white distributions
  (the analyzing color is mapped to flag 1, opponent to flag 2). It does not
  accept rectangles or 15×15 outside 15..20.
- Rapfi is started with `START N` (N=5..22); rectangular/≤22 boards use an
  N×N bounding carrier with all padding intersections blocked with YXBLOCK;
  boards 23..40 use up to four overlapping 22×22 windows and mark results as
  segmented approximation. All returned coordinates are validated inside the
  user's actual board and banned list before acceptance.
