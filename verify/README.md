# Verify a Minecraft Java 26.4.1 result

Run the commands from the project root after [setup](../START.md). Use a new output directory for each world.

## Check the generator

```bash
bash verify/bootstrap.sh
bash verify/run.sh --threads 3 selftest 902413357425 296287933027
build/earthfinder noise-check --seed 902413357425 --device cpu
blood test --release --timeout 600
```

[The bootstrap](bootstrap.sh) verifies the pinned release metadata and server JAR from Mojang. It checks the bundled version and library hashes during extraction. [The Java launcher](run.sh) compiles each adapter against these libraries and caches the class files by source digest.

[TerrainMask](src/TerrainMask.java) uses Minecraft's noise generator, density functions, aquifers, and biome source. The self-test compares the sampled columns against the game. The Blood `noise-check` command compares continentalness and temperature with Minecraft at known coordinates.

The sparse sampler asks Minecraft for up to eight rows of eight columns per call. For strides 3 through 24 it uses the horizontal spacing of the requested samples and checks every Y level as before. Beyond 24 it requests one column at a time. At strides 1 and 2 it still reads entire chunks. The self-test checks partial groups against `getBaseColumn` on both the default and Large Biomes presets.

For a list of candidates, Earthfinder sends up to 128 windows at a time. Java reuses the last terrain generator if the next request has the same seed and preset. The self-test switches both settings and compares each result with a fresh generator.

For an NVIDIA machine, build and check the device module first.

```bash
build/earthfinder gpu-build
build/earthfinder gpu-check
build/earthfinder noise-check --seed 902413357425 --device cuda
EARTH_TEST_CUDA=1 EARTH_TEST_SEARCH=cuda EARTH_TEST_JAVA=1 BLOOD_NO_VERDICT_CACHE=1 blood test --release --timeout 600
```

On an AMD machine, use `--device hip` and `EARTH_TEST_SEARCH=hip`. `EARTH_TEST_CUDA=1` turns on the GPU tests for both.

## Verify a rectangle

```bash
build/earthfinder --seed 8316642498411 --frame 18883198 -10790169 1168 --out run/base
build/earthfinder capture --seed 8316642498411 --frame 18883198 -10790169 1168 --out run/full --world
build/earthfinder audit run/full
build/earthfinder regions run/full
```

The X and Z values identify the center. A width of 1168 gives a height of 584. The northwest column is at X minus 584 and Z minus 292. X increases eastward. Z increases southward.

The first command keeps the requested rectangle fixed. For a search without `--frame`, add `--verify 1` to fit the top estimate against the base terrain. The command writes the result under `match-1`.

For a direct check of one column, use the game adapter.

```bash
bash verify/run.sh column 8316642498411 default 18883263 -10790059
```

[SurfaceSurvey](src/SurfaceSurvey.java) generates FULL chunks in a temporary world. It records the top block, floor, height, material, water flag, and color. The Blood launcher closes the verification process and discards the temporary world. An ordinary Creative save contains the settings that Minecraft needs to regenerate the terrain. A map wall save also contains the gallery chunks and map data.

The Java worker exits when the launcher closes. A complete raw survey has `world.txt`, `materials.txt`, and `terrain.bin` in the same folder. Run `build/earthfinder maps RAW_FOLDER --out run/recovered`. The importer checks chunk counts, record lengths, heights, and material IDs. Use `stamp run/recovered` to create and reopen a save.

For a landing, the finder looks for a patch of dry stable ground with low slope. Minecraft checks the collision space, writes a Creative spawn, and loads a second copy of the save. Earthfinder compares the seed, coordinates, ground block, and chunk status before publishing it.

## Read the evidence

| File | Contents |
|---|---|
| `proposals.json` | The estimated frames and counts of compatible positions for each filter width. |
| `probes.json` | The sparse sample spacing, sampled scores, and fitted frame for each candidate. |
| `verified.json` | The order after base fitting, with the original match number, region footprints and three ocean checks. |
| `location.json` | The measured base frame, scores, and biome names. |
| `columns.npz` | The base mask, little-endian signed heights, and biome indices. Mask values are 0 for water, 128 for low dry ground or other fluid, and 255 for solid land at sea level. |
| `metrics.json` | The finished frame, inclusive bounds, chunk and column counts, and score components. |
| `surface.npz` | The material palette and eleven-byte block records. |
| `terrain.png`, `overlay.png` | Shaded terrain and a copy with the target outline. |
| `probe.png` | The two high-order color bytes encode surface height plus 65. The blue channel holds the material index. |
| `Earth.zip`, `spawn.json` | Optional world settings and the landing checks from the fresh and reopened saves. |

Store seeds as decimal strings in JSON. Some valid Java seeds exceed the exact integer range of browser numbers.

## Check the included surveys

```bash
build/earthfinder baseline --out run/reference
build/earthfinder score results/improved/8316642498411
build/earthfinder regions results/improved/20618520708832
build/earthfinder maps results/improved/8316642498411 --out run/maps
build/earthfinder atlas run/maps
build/earthfinder pack --out run/distribution
```

The first survey has 125,861 land pixels in common with the target out of 220,487 in the union. The second lets you check the Greenland ice and snow counts against the saved block data. The archive includes the two surveys and the source.

## Verify the map items

The [map adapter](src/SurfaceSurvey.java) creates level 0 filled maps and updates them with a server player. It reads the packed color of each pixel and Minecraft's own palette. The [stitcher](../src/map_wall.blood) checks the map centers against the grid, rejects unexplored pixels, and copies each row to the matching position. No terrain shading from the atlas enters this image.

For these two commands, the finder passes `--skip-chunk-save` to the Java worker. The worker flushes Minecraft's saved map data before it exits. It skips the final save of the temporary world's chunks. The block survey and map files are already closed at that point. [The measurements](../BENCHMARKS.md#how-much-temporary-space-do-filled-maps-need) include both modes. This option leaves the gallery and playable world saves alone.

The [gallery writer](../src/gallery.blood) decodes the finished image, checks it against the packed colors and checks the map data saved by Minecraft before it writes the ZIP. It locks the maps so walking around the world won't change them.

The saved colors are exact for that run. Generating the same seed again can change the vegetation. In one pair of 512 × 256 trials, 2,867 map colors changed and one pixel switched between water and another color. Compare saved maps against their own map data. When comparing fresh generations, measure the differences instead of requiring identical files.

## Faster film captures

`film-seeds` and `film-maps` skip work that a map cannot show. They leave out caves, ores and other hidden features, the Nether and the End, and lighting. They fill everything below Y 32 with stone. Land close to Y 128 triggers a second pass up to Y 320. One process loads the game data once for a whole job list, so long lists run faster than many short ones.

For this, `run.sh` makes a local copy of the verified server file in which `NoiseBasedChunkGenerator` can be extended. The copy stays in the cache.

Add `-Dsurvey.exact=true` to `JAVA_OPTS` for complete generation. Trees can differ between two captures of the same wall in either mode, because Minecraft places features from several threads. With features turned off, six walls showed the same land and water in both modes, and 6 of 1,179,648 pixels had a different material.

## Tables for drawing walls without the game

`film-draw` reads Minecraft's terrain settings, blocks, colors, biomes and features from tables. Make them from your own verified server file once:

```bash
bash verify/run.sh draw-tables
```

[DrawTables](src/DrawTables.java) and [DrawStructures](src/DrawStructures.java) write the tables to `~/.cache/mcseedfinder/draw-tables`, or to `$MCSEEDFINDER_CACHE/draw-tables` when that variable is set. `film-draw` looks there when you don't name a tables folder. Give a path after `draw-tables` to write somewhere else. The command replaces the folder only after every file is written. Run it again after a new bootstrap. The tables contain Mojang data, so they stay out of the repository.

The `draw:` tests compare the drawing code with numbers from the game's own classes. Tests that need the tables print a message and pass without checking when the tables are missing. Set `DRAW_TABLES` to test another folder.

```bash
blood test --release -k draw
```
