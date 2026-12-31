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
