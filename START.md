# Find a shape in Minecraft Java

Run these commands from the Earthfinder directory on 64-bit Linux. The project targets Minecraft Java Edition 26.4.1 with the Default Overworld and structures enabled.

## Build the finder

Install [Blood 0.0.22](https://github.com/anomalyco/blood/releases/tag/v0.0.22) and JDK 25. Put `blood`, `java`, and `javac` on your path. The Minecraft download also needs Bash, curl, jq, unzip, and the GNU core utilities.

```bash
blood --version
blood pkg fetch
mkdir -p build
blood build --release -o build/earthfinder
bash verify/bootstrap.sh
build/earthfinder --help
```

The bootstrap downloads the server files from Mojang and verifies their checksums. It stores them under `~/.cache/mcseedfinder`. Set `MCSEEDFINDER_CACHE` before setup to use a different directory. Leave the variable set for later commands.

The CPU solver reads an Overworld density spline from the server JAR. Java runs when you request Minecraft measurements or a save. You can inspect the three bundled surveys before downloading Minecraft.

```bash
build/earthfinder score results/improved/29231098129361
build/earthfinder score results/improved/8316642498411
build/earthfinder regions results/improved/20618520708832
```

The first seed scores **57.63% full land overlap** and **60.26% visible overlap**. The second scores 57.08% and 60.84%.

## Search one seed

```bash
build/earthfinder --seed 42 --device cpu --threads 4 --out run/earth
build/earthfinder data/heart.png --seed 42 --out run/heart
build/earthfinder data/ring.png --seed 42 --grid 21 --columns 12 --out run/ring
```

Open `estimate-1.png` in each output directory. Read the signed seed, coordinates, and search counts in `proposals.json`. These images estimate terrain. A high rank can reflect stronger coverage of individual continents.

For your own shape, pass a PNG with white land and a dark or transparent background. A 1024 × 512 image gives exact control over the target. Center the shape on a 2:1 canvas if its aspect ratio differs. The solver keeps north up. X increases to the right and Z increases down.

## Try nine nearby centers

A good coastline can fall between search points. Add `--sweep` to move the center by one cell in each direction before refining the width. Start with the heart or your own PNG. For Earth, use the same option with `hunt` or `adapt`.

```bash
build/earthfinder data/heart.png --seed 42 --sweep --out run/heart-sweep
build/earthfinder hunt --quadratic --sweep --pool 4096 --take 12 --out run/earth-sweep
```

Use a fresh output directory. `--sweep` needs a movable center, so it cannot be combined with `--wall` or `--frame`. The [timing results](BENCHMARKS.md#moving-the-center) cover both custom shapes and Earth.

## Check the first choice

```bash
build/earthfinder data/heart.png --seed 42 --verify 1 --out run/heart
```

Minecraft measures the base terrain around the proposed rectangle. The finder adjusts the center and width and saves `match-1/location.json`, `columns.npz`, `mask.png`, and `overlay.png`. The heart example should finish at X −20737748, Z 27462552 with a width of 1516 blocks.

Add `--world` to generate finished chunks and a Creative save. This step takes longer. Minecraft must generate every chunk that touches the map.

## Open a verified world

To recreate the highest-scoring checked frame, run the following commands.

```bash
build/earthfinder capture --seed 8316642498411 --frame 18883198 -10790169 1168 --world --out run/best
build/earthfinder atlas run/best
```

Open `run/best/atlas.html` in a browser. Use **Compare** to drag the reference mask over the terrain. Turn off **Compare** and select a block for its height, material, and teleport command.

Extract `run/best/Earth.zip` into the Java Edition `saves` directory. Keep the `Earth-8316642498411` folder intact. Back up any existing world with that name before extracting. The save stores the seed, rules, and a checked landing. Minecraft generates the terrain as you enter the world.

To explore an existing Default world with the same seed, enable commands and run `/tp @s 18883263 96 -10790059`.

## Make a wall of Minecraft maps

If you already know the center X, center Z and width of a view, pass them to `--window`. This example recreates the 988 × 494 view of Africa and Eurasia on 45 maps.

```bash
build/earthfinder wall-capture --seed 25700892991913 --window 22543240 -21199697 988 --out run/africa
build/earthfinder wall-save run/africa
```

The finder surveys the requested blocks and fills each map that touches the view. Open `maps/window.png` for the exact view and `maps/stitched.png` for the full tiles. When the view fills the tiles exactly, the finder writes only `stitched.png`. Widths must be multiples of four up to 4,096 blocks. Every complete map must fit inside the world border.

If you kept the raw output of `verify/run.sh surface-maps`, replace `--seed N` with `--from RAW_DIR`. You can try different windows inside that survey without generating any new chunks.

To make a wall for your own shape, put the same PNG after `wall-capture` and after the survey directory in `audit`. This heart occupies part of a 10 × 5 wall.

```bash
build/earthfinder wall-capture data/heart.png --seed 25173695666161 --window -12056997 11122687 1088 --out run/heart-wall
build/earthfinder audit run/heart-wall data/heart.png
build/earthfinder wall-save run/heart-wall
```

The overlap score covers the requested window. The save and `maps/stitched.png` include the surrounding blocks on every complete tile.

Use `--frame` to specify the edges of a complete 2:1 wall.

```bash
build/earthfinder wall-capture --seed 37179115896491 --frame -15927104 27561408 1536 --out run/americas
build/earthfinder wall-save run/americas
```

The first command generates 4,608 finished chunks and fills 72 level 0 maps. Open `run/americas/maps/stitched.png`. The second command creates a Creative save at `run/americas/maps/Map-wall.zip`. Extract its folder into `saves`.

For a 2:1 wall, choose a width divisible by 256. The western and northern edges must both be 64 blocks below a multiple of 128. Add `--fit` to search for a better frame within the generated area. This keeps adjacent, complete maps in their original order.

Use `--fit-window` to let the finder choose the view from Minecraft's map colors. It checks the outer edges of the complete maps and can move the view slightly to keep the coastline in frame. Use `--window X Z WIDTH` for an exact crop. Both options keep every map item intact.

```bash
JAVA_OPTS="-Xmx6G -XX:ActiveProcessorCount=3" bash verify/run.sh surface-maps 21523034031740 6526144 -17895104 1536 run/survey
build/earthfinder wall-capture --from run/survey --fit-window --out run/framed
build/earthfinder wall-save run/framed
```

Keep `run/survey` to try another window without generating the world again. To maximize land overlap near a particular view, add `--refine-radius` and give the distance in blocks.

```bash
build/earthfinder wall-capture --from run/survey --window 6526120 -17895066 1284 --refine-radius 32 --out run/overlap
```

This finds X 6526100, Z −17895043 at a width of 1,288 blocks. Overlap rises from 50.01% to 54.47%. Check both `maps/window.png` and `maps/stitched.png` before picking a wall. A tighter fit can cut through a coast at the edge of a map.

To cover a survey with partial tiles at the edges, run `build/earthfinder map-wall run/best --out run/best/maps`. The command saves the complete grid and an exact crop called `window.png` when the two differ.

## Use an NVIDIA GPU

Run `build/earthfinder gpu-build` again after updating the finder. The sweep needs the new scoring kernel.

Install a compatible NVIDIA driver and LLVM 21 with the NVPTX backend. The GPU build uses `opt-21` and `llc-21`. Set `LLVM_SUFFIX` to an empty string if those tools have unversioned names.

```bash
build/earthfinder gpu-build
build/earthfinder gpu-check
build/earthfinder --device cuda --seed 42 --out run/gpu
```

The finder compiles Blood work items to NVIDIA PTX. It loads the driver at runtime. Run `gpu-build` again after you change device code. The default `--device auto` uses the CPU if the module or a working driver is unavailable. Use `--device cuda` to require GPU execution.

## Use an AMD GPU

This needs a Radeon from the RX 5000 series or newer, the HIP runtime, and LLVM with the AMDGPU backend and `ld.lld`. On Arch, install `hip-runtime-amd`, `llvm` and `lld`. I tested an RX 9070 with HIP 10.2 and LLVM 23.

```bash
build/earthfinder gpu-build
build/earthfinder gpu-check
build/earthfinder --device hip --seed 42 --out run/gpu
```

`gpu-build` finds the largest AMD GPU in the machine and writes `build/earth.hsaco`. It uses `opt` and `llc` without a version suffix unless you set `LLVM_SUFFIX`. If an NVIDIA driver is loaded, it builds for CUDA instead. Set `EARTH_GPU` to a chip name such as `gfx1201` to choose the AMD target yourself, or to `cuda` for the NVIDIA build.

The finder looks for `libamdhip64.so.7` on the library path, in `/opt/rocm/lib` and in `build`. Without root access, unpack the runtime anywhere and link that file into `build`. `--device gpu` takes whichever module you built. The film and world searches do the same.

## Search selected seeds

```bash
build/earthfinder plan --pool 4096 --take 12
build/earthfinder hunt --pool 4096 --take 12 --ice 0.035 --out run/batch
build/earthfinder hunt --pool 4096 --take 12 --ice 0.035 --out run/batch --resume --probe 3
build/earthfinder confirm run/batch --verify 1 --out run/checked
```

`plan` scores the noise offsets without rendering terrain. `hunt` runs the inverse solver on the selected seeds. Its `best.json` contains estimates. `--probe 3` asks Java to sample the top three before the more expensive block-by-block fit. Read the sample scores in `probes.json` and the base results in `run/checked/verified.json`.

- To pause at the next seed, create an empty `run/batch/stop` file. Remove the file and repeat the command with `--resume` to continue.
- To check a particular sampled seed, replace `--verify 1` with `--pick SEED`. Repeat `--pick` for multiple seeds.
- To cover more signatures, use `--rounds N` with a new output directory. Each round takes a separate pool of signatures. Set `--start` to choose the first index.
- For clearer continent outlines, try `build/earthfinder hunt --shorelines --pool 4096 --take 12 --out run/coast`. You can also use `--shorelines` with `adapt`. This option applies to the fast Earth search at widths 12, 14, 16 and 18. [See the trade-off in open water](BENCHMARKS.md#how-much-does-the-shoreline-filter-change).
- To [score neighboring cells together](METHOD.md#compare-neighboring-noise-samples), use `--quadratic` in place of `--shorelines` in `hunt` or `adapt`. This adds a second pass at the same four widths. Use a fresh output directory when switching filters. To resume a quadratic run from before the row alignment fix, use the [matching revision](https://github.com/Grammercy/mcseedfinder/tree/5a298fc364758f3b33b4b748806bc03b9192523e).
- To drop the polar preference, set `--ice 0`. Custom masks use the analytic selector. Pass `--thorough` for the full set of search stages.
- To combine Earth runs, use `build/earthfinder screen run/batch run/other --out run/mixed --probe 12`. The shortlist balances overall overlap, continent coverage, and separate ice objectives.

Run `build/earthfinder regions run/checked/match-1` to check the Australian, Greenland and Antarctic footprints. The `ocean` values report the clearest Atlantic, Southern and Indian Ocean paths in reference pixels. A zero means a land barrier blocks the corridor. Ice and snow counts are available only for finished surveys.

The checkpoint manifest covers the mask, schedule, model, and search settings. You can switch devices when resuming. Give a changed search its own directory. The fast Earth search uses format 3 by default, format 4 with `--shorelines` and format 5 with `--quadratic`. With `--wall`, the calibrated search uses format 7 and `--thorough` uses format 6. A sweep uses format 8. You can read older results with `sketch` or `screen`, but you need a fresh output directory to run the new scoring rules on those seeds.

## Search whole maps

If you want a 10 × 5 wall with no partial tiles, search at a width of 1,280 blocks.

```bash
build/earthfinder hunt --wall --quadratic --grid 17 --columns 14 --pool 4096 --take 6 --out run/walls
build/earthfinder hunt --wall --quadratic --grid 17 --columns 14 --pool 4096 --take 6 --out run/walls --resume --probe 2 --stride 16 --verify 1
```

The first command proposes complete walls. The second asks Minecraft to sample two of them and check one at block resolution. The center and width stay fixed during those checks. You can choose a stride of 4, 8, 16 or 32 blocks.

| Width in blocks | Maps | Search settings |
| ---: | ---: | --- |
| 768 | 6 × 3 | `--grid 21 --columns 12` |
| 1,280 | 10 × 5 | `--grid 17 --columns 14` |
| 1,536 | 12 × 6 | `--grid 16 --columns 16` |
| 1,792 | 14 × 7 | `--grid 14 --columns 16` |

The wall width rounds to the nearest multiple of 256 blocks, up to 4,096. You can also use `--wall` with one seed, another mask or `adapt`. To try a six-by-three wall with the ring, run the command below.

```bash
build/earthfinder data/ring.png --seed 42 --grid 21 --columns 12 --wall --out run/ring-wall
```

For an existing search, use [`recognize --wall`](#try-a-different-outline-on-the-same-locations) to compare nearby map boundaries. [See the paired timings](BENCHMARKS.md#searching-whole-map-walls).

## Try a different outline on the same locations

```bash
build/earthfinder sketch run/batch --out run/cache
build/earthfinder recognize run/cache --rays 2 --keep 12 --detail --wall --probe 4 --stride 16 --out run/edges
build/earthfinder confirm run/edges --wall --verify 1 --out run/aligned
```

The first command stores one small terrain estimate per location. Run it again as the hunt grows. It skips batches whose coordinates have stayed the same.

To try every location retained for a seed, run `build/earthfinder sketch run/batch --alternates --out run/extra`. Pass `run/extra` to `recognize`. This works on a single hunt, even while it runs. The finder scores the locations separately and keeps the best framing per seed. On a 256-seed hunt I could check 2,304 locations by rereading the checkpoints.

The second command checks the sides of the coast, then measures the leading outlines at 256 × 128. Compare `estimates-1.png` with `base-samples-1.png`. Minecraft supplies the samples in the second picture. Their order follows `probes.json`. Match by seed when comparing ranks.

Use `--rays 1` for tight coastlines or `--rays 3` for more tolerance. Use `--landmarks 0` to drop the Earth landmark bonus. To score the same locations against a different shape, pass `--mask data/heart.png` to `recognize`. The cache contains locations proposed for the first target. A new search for the heart can find places outside that set.

## Check likely shorelines at sea level

A smooth preview can put an island on the wrong side of a channel. To check the same shortlist against a more detailed terrain model, run

```bash
build/earthfinder recognize run/edges/recognition.json --wall --sea-level --keep 12 --sheets 1 --out run/sea
```

Open `run/sea/estimates-1.png`. The finder reranks the saved coordinates, so match views by seed. To let Minecraft check the top four as well, add `--probe 4 --stride 16`.

You can also use `--sea-level` in place of `--detail` when reading a cache. Both compare the leading outlines at 256 × 128. The sea level calculation takes more work per point, so start with a small `--keep`. It leaves the first pass over the cache unchanged.

## Learn between search cycles

Use `adapt` to run a series of calibrated Earth hunts. Each cycle selects a new set of offsets, searches its chosen seeds and fits the selector for the next cycle. Here each cycle inspects 65,536 offset signatures and searches 128 seeds.

```bash
build/earthfinder adapt --out run/series --cycles 2 --take 128 --start 393216000
build/earthfinder adapt --out run/series --cycles 3 --take 128 --start 393216000 --resume
build/earthfinder screen run/series --refine 128 --per-goal 3 --out run/detailed
```

The second command extends the first run by one cycle. To pause, create an empty `run/series/stop` file. Remove it before you resume. Keep the initial model, start, pool size, rounds per cycle, and search settings the same. The program restores each cycle's seed checkpoints, refits the selectors in order, and checks the schedule before reusing any results. `best.json` covers all completed cycles. Pass the parent directory to `screen` for the entire series or a directory such as `run/series/cycle-2` for just that cycle.

The initial model stays in use until at least 64 observations are available. Training retains the most recent 65,536 observations. `--probe` and `--verify` apply once to the combined leaderboard at the end. See [how the selector works](METHOD.md#choose-seeds-from-offsets).

## Refine an Earth shortlist

For a large archive, use a more detailed estimate to choose which seeds will get a Java probe.

```bash
build/earthfinder screen run/batch --refine 256 --per-goal 4 --out run/detailed
build/earthfinder screen run/detailed/refined.json --out run/sample --probe 12 --stride 12
build/earthfinder confirm run/sample --out run/base --verify 3 --world
```

The first command refits up to 256 distinct seeds. It tests continuous ocean gaps and the connectivity of Australia, Greenland, and Antarctica. The second command can reuse those estimates. Add `--seen run/sample` to a later screen to skip seeds that already have Java probes. All scores in `refined.json` remain estimates.

The last command checks the top three base maps and exports a finished world for the highest-ranked one. Read its match number in the first entry of `run/base/verified.json`.

To revisit an earlier experiment, pass `screen` a single `.npz` file or a directory containing `batch*.npz` files. The old 22- and 24-column formats require `--refine`. The finder recalculates the missing visible and polar scores before writing any results. It can also read 40-column winter experiments.

## Train a selector

A calibrated Earth hunt exports one observation per seed with a valid candidate. Train on at least 64 observations. Use a separate pool for evaluation.

```bash
build/earthfinder hunt --start 334233600 --pool 65536 --take 32 --rounds 2 --out run/train
build/earthfinder train --out run/selector.npz run/train/observations.npz
build/earthfinder plan --model run/selector.npz --start 334364672 --pool 8192 --take 8
```

The example exercises the training path. The included model uses a larger training set. See [the method](METHOD.md) for the score definitions and [the checks](verify/README.md) for reproduction commands.
