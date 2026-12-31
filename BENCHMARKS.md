# Measuring the search

I timed repeated searches on an Intel Core i7-10750H and NVIDIA GeForce RTX 2070 under Linux. Other jobs shared the CPU and GPU. The ranges below include the resulting variation.

The timing runs below used Blood 0.0.22 in release mode, seed 42, the Earth mask, grid 16 and a single 16-column filter. Each experiment alternated the old and new builds. The timing starts after the target, device, and reusable search tables are ready. Minecraft verification runs separately.

## Coordinate reconstruction

The original pairing loop solved two modular equations for each compatible pair. The new loop computes a phase once per peak. It checks eight pairs at a time against the world border and reconstructs coordinates for the survivors.

| Measurement | Before, median in ms | After, median in ms | Before range | After range |
|---|---:|---:|---:|---:|
| Coordinate join | 63.79 | 2.97 | 59.80 to 151.67 | 2.69 to 3.25 |
| Whole proposal stage | 137.01 | 79.24 | 109.09 to 225.28 | 51.39 to 90.62 |

The coordinate calculation ran **21.5 times as fast** at the median. The entire proposal stage ran **1.73 times as fast**. Tile generation, patch scoring and other work still take time.

Every one of the 48 measurements retained the same 14,908 left peaks and 15,255 right peaks. Of 886,624 compatible pairs, exactly 105,961 passed the border test. The [order tests](src/lift_tests.blood) check each accepted index and its position against direct reconstruction.

## Peak selection

A second experiment started with the faster coordinate join. The new quantile routine uses a small sample to find a starting cutoff. It then partitions the relevant tail of the original sample and checks the exact rank.

| Measurement | Before, median in ms | After, median in ms | Before range | After range |
|---|---:|---:|---:|---:|
| Peak selection | 19.48 | 10.48 | 14.99 to 62.04 | 6.38 to 25.89 |
| Whole proposal stage | 80.21 | 71.62 | 68.76 to 122.95 | 35.15 to 101.32 |

The median peak-selection time fell by 46%. The two whole-stage ranges overlap. The [selection tests](src/selection_tests.blood) exercise ties and uneven sample counts.

## CPU tile generation and filter scoring

The first CPU implementation computed the fractional coordinates and interpolation weights five times per pixel. The [new tile routine](src/tile_cpu.blood) computes them once per axis and octave. Rows that share a lattice cell reuse the same four gradients for eight horizontal samples at a time. [The scalar reference test](src/tile_cpu_tests.blood) compares the bits of every sample, including the padded edges and the last partial worker chunk.

[The filter loop](src/cpu.blood) now works on three groups of eight adjacent windows together. Each group keeps a separate accumulator so the original order of floating-point additions stays intact.

I ran five alternating pairs of processes for each comparison. Each process used four workers and timed three iterations. Each row reports the median of 15 samples per build. The first two rows isolate individual stages. The third measures both changes together.

| CPU measurement | Before | After | Speedup |
|---|---:|---:|---:|
| Two noise tiles | 3336.94 ms | 616.60 ms | 5.41× |
| Filter scoring | 964.78 ms | 584.13 ms | 1.65× |
| Full calibrated search | 6044.52 ms | 3268.80 ms | 1.85× |

The complete searches took 5.34 to 7.19 seconds before the changes and 2.72 to 4.10 seconds afterward. The median user CPU time per group of three searches fell from 56.11 to 25.28 seconds. All 30 trials returned X 8818400, Z 9226653, width 1708, and exactly the same estimated overlap. This comparison uses the calibrated 16-column filter. The default three-filter search explores different placements.

Use `--device cpu --threads 4 --count 3` with the benchmark commands below to measure this case. The CPU measurement files use the prefixes `cpu-rows`, `cpu-bands`, and `cpu-fast`. The scalar tile reference is in `cpu-original.jsonl`.

## Reusing work across GPU rows and columns

A GPU thread now samples four adjacent rows in one column. All four use the same horizontal coordinate. When they fall in the same noise cell, the thread can reuse the four corner gradients too. The patch filter reads two coefficients at a time in the original addition order.

On the shared RTX 2070, the [eight paired hunts](results/blood/measurements/gpu-rows.tsv) took 41.35 seconds in total on the [previous build](https://github.com/Grammercy/mcseedfinder/commit/feb2f3fda22ec44b6f9b003c0208b04c9067bd06) and 38.96 seconds after the change. The new kernels won five pairs and lost three. All 192 seed checkpoints, the selected jobs and the eight shortlists matched byte for byte.

Each pair used the same start offset, a pool of 8,192 signatures, 24 selected seeds and two CPU threads. The first build alternated each round. Times cover the search after seed selection. Another [216 paired trials](results/blood/measurements/gpu-widths.tsv) checked eight filter widths. Every trial returned the same center, width and predicted overlap. Some widths, particularly eight columns, ran slower in this test. The default Earth plans use 12 through 20 columns.

## Packing the GPU selection mask

The [previous build](https://github.com/Grammercy/mcseedfinder/commit/c07968b22f6b63bb2732383b4e92ce12b1a8b80a) stored a score for every position. The new CUDA pass scores a sample, picks a cutoff and packs the full set of decisions as bits. It also stores one value per patch cell in the calibrated search.

For seed 42 at grid 16 and width 16, the left tile has 5,392 cells on each side. Its 110.91 MiB score array is gone. The sample takes 0.77 MiB and the selection mask takes 3.47 MiB. Storing the 14,908 left and 15,255 right patches now takes 14.73 MiB in total, down from 58.91 MiB. These sizes cover the named buffers.

I paused the other GPU search and alternated the two builds on the RTX 2070. All times exclude startup and Minecraft verification.

| Workload | Before | After | Time saved | Identical results |
|---|---:|---:|---:|---:|
| [12 hunts](results/blood/measurements/gpu-packed-hunts.tsv) | 20.26 s | 19.41 s | 4.2% | 288 of 288 checkpoints |
| [36 combinations of grid, width and seed](results/blood/measurements/gpu-packed-widths.tsv) | 26.17 s | 24.81 s | 5.2% | 432 of 432 frames and overlap estimates |

Each hunt selected 24 seeds from 8,192 signatures and used two CPU threads. The jobs and shortlists matched byte for byte. The new build won 11 of 12 pairs. For the second test, I used `bench --fast --count 12 --threads 2` with the parameters in each row. The table gives the sum over all repetitions. The new build won 35 of 36 combinations.

In `bench --stages`, correlation now includes the cutoff and mask generation. The peaks stage measures the transfer, unpacking and grouping of positions. Compare the sum of those two stages across versions.

## Moving the center

The [position sweep](METHOD.md#reuse-terrain-across-nine-centers) cut mean search time for the [heart and ring](results/blood/measurements/sweep-shapes.tsv) from **353 to 250 ms** on CUDA. The sweep was faster in all 72 comparisons. Mean sampled land overlap changed from 70.33% to 70.53%. The estimated difference was +0.20 percentage points with an approximate 95% interval of −0.52 to +0.91. These percentages describe the two custom masks only.

I tried both masks on the same 36 seeds. Sixteen used grid 18 and width 14, the other 20 used grid 16 and width 16. I alternated which method ran first, asked for six results and timed the search after setup. Java sampled 462,360 base terrain columns in 127 distinct windows. Each window used a stride of 16 blocks. I grouped the paired differences by seed for the interval because each seed contributed two shapes.

For Earth, four [paired runs](results/blood/measurements/sweep-time.tsv) took 163.13 seconds with a beam of 304 and 154.23 seconds with `--sweep` and its default beam of 148. Each run used `--quadratic --grid 16 --columns 16 --fraction 0.00087 --ice 0.009 --limit 24` with two CPU threads and CUDA. Each process had a CPU quota of 14% of one core. The comparison includes the change in beam size.

The runs selected the same 512 seeds. I compared the top [coastline previews and Java samples](results/blood/measurements/sweep-earth.tsv) for each seed. After rounding centers to four blocks and widths to 64, 96 pairs shared the same window. I counted those differences as zero. Java sampled 3,848,168 base terrain columns across the other 416 pairs at a stride of 16. The coastline rank changed by +0.37 percentage points on average, with an approximate 95% interval of −0.03 to +0.77. Sampled land overlap changed by +0.08 points, with an interval of −0.19 to +0.34. Neither measurement establishes a consistent improvement in shape.

## Waiting for CUDA

I compared the driver's default scheduling with blocking synchronization in [six pairs of runs](results/blood/measurements/gpu-wait.tsv). Each pair used the same 64 seeds, with the order reversed on alternate runs. All 384 sets of checkpoints, the selected jobs, the observations and the leaderboards matched byte for byte.

The host spent **21.34 CPU seconds** on the blocking runs and **29.42 CPU seconds** under the default policy. Elapsed time fell from 210.20 to 153.22 seconds in total. These runs shared an RTX 2070 and each had a CPU quota of 14% of one core. The time saved depends on how much CPU time the host can use while the GPU is busy.

Both runs used `hunt --device cuda --threads 2 --sweep --quadratic --grid 17 --columns 14 16 --fraction 0.00087 --ice 0.009 --limit 24`. The timing file includes the pool, start index, wall time and CPU time for each process.

## Changes I left out

A GPU memory pool increased the median time of a complete calibrated search from 84.84 to 85.36 ms across 40 runs per build. The ranges were 55.31 to 181.18 ms and 53.79 to 187.44 ms. I kept the simpler allocator. Two variants that processed more filter taps per loop also failed to show a repeatable reduction in the total time.

## Repeat a measurement

Build the binary and GPU module as described in [the setup guide](START.md). The first command synchronizes the GPU between proposal stages. The second times complete searches, including refinement and scoring.

```bash
build/earthfinder bench --stages --device cuda --seed 42 --grid 16 --columns 16 --count 8
build/earthfinder bench --fast --device cuda --seed 42 --grid 16 --columns 16 --count 10
```

Use the same options with `--device cpu` to measure CPU execution. Compare the selected frame, pass counts, scores and setup cost as well as elapsed time. For a new optimization, alternate the order of the builds and repeat both commands under similar load.

The [timings](results/blood/measurements) include one JSON line per run. Files starting with `crt` cover the join, `tail` the quantile, and `pool` the allocator. There are 24 measurements per side for each proposal experiment and 40 per side for the full-search experiment.

## What changed when the search started scoring coastlines earlier?

I ran the same 256 seeds through the [previous solver](https://github.com/Grammercy/mcseedfinder/commit/1218edbda3a8a6d82ed14fbdd7d5aa10aece5755) and the new one. Each solver picked its own locations. Minecraft Java 26.4.1 then sampled the best 64 from each run at a spacing of 16 blocks. The table shows averages for the ten highest ranked Java samples in each group.

| Metric | Previous | Earlier coastline scoring |
|---|---:|---:|
| Land intersection over union | 0.493 | 0.448 |
| Coastline score | 0.294 | 0.301 |
| Open water score | 0.767 | 0.838 |
| South America score | 0.427 | 0.572 |
| Australia score | 0.258 | 0.323 |

The new search found more room between continents at a cost in total land overlap. The change in coastline score was small. Across all 64 samples per run it went from 0.268 to 0.266. The open water score measures distance from land in the target oceans. A score of 0.838 does not mean that 83.8% of the ocean pixels matched.

The [individual samples](results/blood/measurements/coasts.tsv) include the seed, location and rank. Each run started at offset 627179520 with a pool of 65536 and a take of 256. This experiment used the first location per seed. The optional `sketch --alternates` pass can also check the other retained locations.

## How much does the shoreline filter change?

Both runs selected the same 1,024 seeds from 262,144 offset signatures. None of the seeds appeared in the training list. Across all 1,024 previews, the mean outline score rose from 25.57 to 25.88 and predicted land overlap fell from 47.28% to 47.09%.

In 449 cases the two proposed centers differed by more than 200 blocks in total east-west and north-south displacement. I sorted those seeds by remainder after division by 42,976,691 and took the first 128 for a paired comparison. I also checked the top 42 previews from each run. Those lists shared 20 seeds. Java Edition 26.4.1 sampled base terrain every 16 blocks and the finder adjusted each view on that grid.

| Java samples | Search | Land overlap | Outline | Open water | Continent balance |
|---|---|---:|---:|---:|---:|
| Same 128 seeds | Default | 45.29% | 25.10 | 76.58 | 21.60 |
| Same 128 seeds | `--shorelines` | 45.27% | 26.20 | 76.30 | 23.28 |
| Top 42 per run | Default | 45.48% | 29.53 | 79.32 | 27.41 |
| Top 42 per run | `--shorelines` | 45.39% | 30.88 | 77.28 | 29.79 |

The last three columns are scores out of 100. The top 42 gained 1.35 outline points but lost 2.04 open water points. The [sample rows](results/blood/measurements/shoreline-samples.tsv) include both proposals and adjusted coordinates. The `pair` and `top42` columns select the groups above. A row can belong to both. These averages describe the sampled terrain. A finished map can change when Minecraft adds vegetation, ice and structures.

To repeat the preview comparison on CUDA, run the commands below twice, using a fresh directory and adding `--shorelines` to the second hunt.

```bash
out=run/default
build/earthfinder hunt --out "$out" --start 810024960 --pool 262144 --take 1024 --grid 18 --columns 16 --fraction 0.00087 --beam 280 --ice 0.009 --device cuda --threads 2 --limit 6
build/earthfinder sketch "$out" --alternates --device cuda --threads 2 --out "$out/extra"
build/earthfinder recognize "$out/extra" --rays 3 --keep 1024 --sheets 1 --detail --threads 2 --device cuda --out "$out/all"
```

To repeat the terrain check, use all 185 distinct seeds in the table. Run this once for each value of `out` above.

```bash
tail -n +2 results/blood/measurements/shoreline-samples.tsv | cut -f1 | sort -u | jq -R . > "$out/seeds.jsonl"
jq --slurpfile ids "$out/seeds.jsonl" 'map(select(.frame.seed as $id | $ids | index($id)))' "$out/all/recognition.json" > "$out/picks.json"
build/earthfinder recognize "$out/picks.json" --keep 185 --probe 185 --stride 16 --device cuda --threads 2 --out "$out/samples"
```

## What changes with the quadratic filter?

The runs here and in the next two sections used the [earlier filters](https://github.com/Grammercy/mcseedfinder/tree/5a298fc364758f3b33b4b748806bc03b9192523e/data/quadratic.npz). The current fitter centers seven- and nine-row patches on their middle row. Only the filters for widths 14 and 18 changed.

On 1,024 seeds the [quadratic filter](METHOD.md#compare-neighboring-noise-samples) changed 399 proposals. The other 625 seeds produced exactly the same coordinates and width. The comparison uses the same seed list as the shoreline experiment above.

In the preview, the finder estimated a gain of 0.16 percentage points in land overlap and 0.20 points in outline score across all 1,024 seeds. For an independent terrain check, Minecraft Java 26.4.1 sampled both proposals for each of the 399 seeds, for a total of 3,811,872 columns. The [paired results](results/blood/measurements/quadratic.tsv) include each proposed rectangle and the rectangle chosen after sampling.

| Score | Shorelines, 399 seeds | Quadratic, 399 seeds | Change across all 1,024 |
| --- | ---: | ---: | ---: |
| Land overlap | 45.13% | 45.24% | +0.04 ± 0.16 |
| Outline | 25.72 | 26.02 | +0.12 ± 0.15 |
| Open water | 76.69 | 76.90 | +0.08 ± 0.33 |
| Continent balance | 22.57 | 22.95 | +0.15 ± 0.20 |
| Overall rank | 35.71 | 35.93 | +0.09 ± 0.19 |

Land overlap is a percentage. The other scores run from 0 to 100. A positive change favours the quadratic filter. The last column counts each identical proposal as a difference of zero. The margin is 1.96 times the standard error of the paired differences. All five intervals include zero. There is too little evidence here to make this filter the default.

To repeat this comparison, use the two command blocks in the [shoreline experiment](#how-much-does-the-shoreline-filter-change). Run the hunt once with `--shorelines` and once with `--quadratic`, using separate output directories. In the sample commands, replace `shoreline-samples.tsv` with `quadratic.tsv` and both occurrences of `185` with `399`.

## Searching whole map walls

In four paired hunts, adding `--wall` cut the mean time per batch of 128 seeds from 28.60 to 23.86 seconds (16.6%). Both searches used the same 512 seeds. The wall search took less time in every pair. The [timings](results/blood/measurements/wall-time.tsv) cover the entire `hunt` process, including seed selection and writing checkpoints. The CPU quota was 21% of one core, with a 13 ms period. Other work was running. Absolute times depend on that limit.

After each hunt I ran the same `sketch --alternates` and `recognize --wall` commands. The [results by seed](results/blood/measurements/wall-preview.tsv) compare complete map rectangles estimated from the noise. Higher is better. Outline and open water are scores on a scale of 0 to 100. Minecraft did not generate these worlds.

| Initial search | Land overlap | Outline | Open water |
| --- | ---: | ---: | ---: |
| Free placement | 44.33% | 21.33 | 78.63 |
| Whole maps | 44.89% | 23.03 | 79.50 |

The mean paired gains were 0.56 ± 0.31 percentage points for overlap, 1.71 ± 0.30 points for the outline and 0.87 ± 0.61 points for open water. Each margin is 1.96 times the standard error of the 512 differences. The comparison covers one grid and one filter.

For the first pair, use `start=835977216` in both runs. Add `--wall` to the second hunt and give it its own output directory. The next pairs start at 836042752, 836108288 and 836173824. Alternate which search runs first.

```bash
start=835977216
out=run/free-$start
build/earthfinder hunt --quadratic --start "$start" --pool 65536 --take 128 --grid 17 --columns 14 --fraction 0.00087 --beam 280 --ice 0.009 --device cuda --threads 2 --limit 6 --out "$out"
build/earthfinder sketch "$out" --alternates --device cuda --threads 2 --out "$out/more"
build/earthfinder recognize "$out/more" --wall --rays 3 --keep 128 --sheets 1 --detail --device cuda --threads 2 --out "$out/all"
```

## Sampling closer to the wall center

On 512 seeds, interpolating the two noise patches at the aligned center changed the leading location for 175 seeds. It took 171.95 seconds to search all four groups, up from 167.24 seconds. The search took 2.8% longer and the coastline scores improved. The changes in land overlap and open water were inconclusive.

Minecraft Java 26.4.1 checked both locations for each of the 175 changes. That covered 1,594,496 columns at a stride of 16 blocks. The first two columns of scores below cover those 175 pairs. The last column includes all 512 seeds, with zero change for the 337 that chose the same location. Values use a 0–100 scale and the intervals are approximate paired 95% ranges for the mean change.

| Measure | Original center | Aligned center | Mean change across all seeds |
|---|---:|---:|---:|
| Land IoU | 42.28 | 42.40 | +0.04 ± 0.22 |
| Coastline | 21.52 | 22.84 | +0.45 ± 0.21 |
| Coastline by region | 31.45 | 32.98 | +0.52 ± 0.25 |
| Open water | 75.48 | 75.87 | +0.13 ± 0.44 |
| Straits | 28.25 | 30.14 | +0.65 ± 1.21 |
| Combined rank | 40.85 | 43.43 | +0.88 ± 0.33 |

Each [timed run](results/blood/measurements/alignment-time.tsv) used 128 seeds from a pool of 65,536 offset signatures. The two builds ran in alternating order with `--wall --quadratic --grid 16 --columns 16 --fraction 0.00087 --beam 280 --ice 0.009`. After each run, `sketch --alternates` and `recognize --wall --rays 3 --keep 128 --sea-level` selected one view per seed. The [paired measurements](results/blood/measurements/alignment.tsv) include the coordinates and both sets of scores. The Java rows describe sparse samples of base terrain. They do not measure the final map items.

## Predicting land at sea level

Minecraft Java 26.4.1 sampled 353 locations, each in a different seed. None of these views were in the 80 used to tune the estimate. They come from a coastline search, so errors on these views may differ from errors at random coordinates.

| Preview | Errors in 1,304,288 samples | Errors in 274,231 shoreline samples |
| --- | ---: | ---: |
| `--detail` | 68,984 (5.29%) | 60,080 (21.91%) |
| `--sea-level` | 21,438 (1.64%) | 19,573 (7.14%) |

The Java verifier sampled one column per 16 × 16 blocks. A column counted as land if its highest solid block was at Y 62 or higher. A shoreline sample has an immediate neighbour with a different classification to the north, south, east or west. A narrow channel between two samples can still go undetected. CPU and CUDA produced the same four error counts.

To repeat the comparison, run these commands from the repository root after [setup](START.md#build-the-finder). The [input file](results/blood/measurements/sea-level.tsv) gives the seed, center, width, stride, world preset and output name for each location.

```bash
mkdir -p run/waterline
cp results/blood/measurements/sea-level.tsv run/waterline/jobs.tsv
( cd run/waterline && bash ../../verify/run.sh --threads 2 batch jobs.tsv > timings.tsv )
export EARTH_TEST_SEA="$PWD/run/waterline" BLOOD_NO_VERDICT_CACHE=1
blood test --release -k "compare sea level previews" --show-output --timeout 600
```

For the GPU run, first [compile the CUDA kernels](START.md#use-an-nvidia-gpu), then repeat the test with `EARTH_TEST_CUDA=1`.

### How close are the previews to finished worlds?

The next comparison uses nine [surface surveys](results/blood/measurements/finished-shores.tsv) from the repository. Each preview has 256 × 128 samples. For each sample the test reads the corresponding column in a finished chunk. The top visible block counts as land if it contains no water. This includes trees and ice. The two tests use different locations, resolutions and definitions of land.

| Preview | Errors in 294,912 samples | Errors in 25,434 shoreline samples |
| --- | ---: | ---: |
| `--detail` | 13,473 (4.57%) | 9,042 (35.55%) |
| `--sea-level` | 6,555 (2.22%) | 4,728 (18.59%) |

The new preview made fewer mistakes on all nine surveys. CPU and CUDA agreed on the error counts. This comparison measures how accurately the finder predicts the Minecraft coast. A higher score against the Earth mask is a separate question.

To check the numbers locally, run

```bash
EARTH_TEST_SURFACES="$PWD/results/improved" BLOOD_NO_VERDICT_CACHE=1 blood test --release -k "completed Minecraft chunks" --show-output --timeout 600
```

## How much temporary space do filled maps need?

Both map commands ask Minecraft for every chunk under the requested tiles. Once the server has written the map data, the finder can discard the temporary world. Saving the chunks at shutdown used to take most of the space.

| Command | Maps | With chunk saves | Map data only | Peak memory with chunk saves | Peak memory with map data only |
|---|---:|---:|---:|---:|---:|
| `wall-capture` | 8 | 14.3 MB | 1.6 MB | 1,897 MiB | 1,106 MiB |
| `map-wall` | 18 | 25.2 MB | 0.36 MB | 2,444 MiB | 1,040 MiB |

These are [four runs of the Java worker](results/blood/measurements/map-storage.tsv) in Java Edition 26.4.1. Sizes measure the temporary directory after exit. The eight-map run includes a block survey. The other run records only map items. The CPU quota changed during the runs, so the elapsed times don't measure the improvement.

Every pixel agreed with the saved map item in its own run. Across fresh generations the eight-map walls matched exactly. In the larger pair 36 of 294,912 colors differed. All 36 pixels kept the same land or water classification.

## How many windows should one Java process check?

Earthfinder used to start a new JVM every 64 windows and keep every terrain generator alive until the process exited. It now handles up to 128 windows per process and keeps one generator. Consecutive windows from the same seed and preset reuse it.

I checked two lists of 128 worlds with each version. The lists used different seeds and ran in opposite order. Both versions sampled every 16 blocks, with two Java workers and a 5 GiB heap limit. The masks matched byte for byte across 1,231,368 columns. All metadata except timing matched too.

| List | Two calls of 64 | One call of 128 | Peak memory before | Peak memory after |
|---|---:|---:|---:|---:|
| A | 1,046.63 s | 964.13 s | 716 MiB | 592 MiB |
| B | 1,057.87 s | 854.00 s | 745 MiB | 503 MiB |

Both builds ran under the same CPU quota of 13% of one core. These [process timings](results/blood/measurements/java-batches.tsv) include startup. For two calls, the table uses their total elapsed time and the larger peak resident set. Each row in the [input lists](results/blood/measurements/java-windows.tsv) gives a window in processing order.

## Grouped Minecraft samples

At a spacing of 16 blocks, the Java sampler ran **1.58× as fast** on the median pair. It won 9 of 12 comparisons at that spacing. The [84 paired runs](results/blood/measurements/java-groups.tsv) found no differences across 177,660 sampled columns, including heights and biomes where requested.

| Spacing in blocks | Median speedup | Faster runs out of 12 |
|---:|---:|---:|
| 3 | 4.44× | 12 |
| 4 | 2.13× | 12 |
| 8 | 1.93× | 12 |
| 12 | 1.73× | 12 |
| 16 | 1.58× | 9 |
| 24 | 1.20× | 12 |
| 32 | 0.96× | 3 |

[TerrainMask](verify/src/TerrainMask.java) sends up to 64 columns to one Minecraft noise calculation. Wider spacing can make this slower because Minecraft has to cover a larger area. The 32-block runs use individual columns in both builds.

For each seed, I timed the [previous sampler](https://github.com/Grammercy/mcseedfinder/blob/3bd565e783650b87848e3b0077329b2cb7fab948/verify/src/TerrainMask.java) and the grouped sampler in the same Java 25 process with one worker. After two warm-up views, I alternated which implementation went first. Each ratio divides the old wall time by the new wall time for the same view. The timer covers the call to `sample`, excluding JVM startup, file writes and map fitting. The process had a 46% share of one core while another search ran on the laptop. These timings apply to sparse probes. Finished map walls still require full chunk generation.
