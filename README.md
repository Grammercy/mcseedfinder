<img src="assets/icon.svg" width="52" height="52" alt="">

# Earthfinder

Find a coastline in Minecraft Java. Start with one of these seeds or give the finder a black and white image of the shape you want.

## Search your own worlds

Install [Blood 0.0.22](https://github.com/anomalyco/blood/releases/tag/v0.0.22) and JDK 25 on Linux. See the [setup guide](START.md) for dependencies and GPU support.

```bash
blood pkg fetch
mkdir -p build
blood build --release -o build/earthfinder
bash verify/bootstrap.sh
build/earthfinder data/ring.png --seed 42 --grid 21 --columns 12 --out run/ring
```

Open `run/ring/estimate-1.png`. Replace `data/ring.png` with a PNG of your own, using white for land and black for water. Omit the image to search for Earth. Add `--verify 1` to check the best estimate in Minecraft.

The [solver](METHOD.md) works backward from two repeating noise patterns to coordinates where they line up. Blood handles the search, scoring, and map assembly. Two small Java programs ask Minecraft for terrain and filled maps.

[Verify a result](verify/README.md) · [Make a film from maps](FILM.md) · [Read the timings](BENCHMARKS.md)

<!-- repository-results -->

## Try a seed

![Seed 21523034031740 on 66 adjacent Minecraft maps](results/improved/21523034031740/maps/stitched.png)

Start with **21523034031740**. On the left, a channel runs between the Americas. Across the Atlantic, Africa tapers to a point below a long stretch of green coastline. The small sandy island is Australia. South America almost touches Antarctica, which is mostly forest. Greenland is missing.

Use **Java Edition 26.4.1** with the default Overworld and structures enabled. The teleports take you to dry ground near the center of each view. They require commands.

| Seed and view | What to look for | Teleport | In game | Save |
|---|---|---|---|---|
| [21523034031740](results/improved/21523034031740/maps/window.png) | Both Americas, a long Asian coast and a sandy Australia | `/tp @s 6526169 75 -17895236` | [11 × 6](results/improved/21523034031740/client/wall.png) | [Download](results/improved/21523034031740/maps/Map-wall.zip) |
| [6302142093029](results/improved/6302142093029/maps/window.png) | An open Atlantic and a rocky tip on South America. Australia is missing. | `/tp @s 6170123 67 -4462470` | [11 × 6](results/improved/6302142093029/client/wall.png) | [Download](results/improved/6302142093029/maps/Map-wall.zip) |
| [38772207619420](results/improved/38772207619420/maps/window.png) | A narrow Central America, an open Atlantic and a snowy southern coast. Australia is missing. | `/tp @s 4135220 64 -24347498` | [13 × 8](results/improved/38772207619420/client/wall.png) | [Download](results/improved/38772207619420/maps/Map-wall.zip) |
| [97620863762783](results/improved/97620863762783/maps/window.png) | A narrow Central America and a wide Atlantic. Australia is missing. | `/tp @s -24895612 69 -6319979` | [15 × 8](results/improved/97620863762783/client/wall.png) | [Download](results/improved/97620863762783/maps/Map-wall.zip) |
| [83324470323946](results/improved/83324470323946/maps/stitched.png) | A wide Atlantic, a sandy tip on Africa and a chain of islands east of Asia. | `/tp @s 28605685 64 15603630` | [12 × 6](results/improved/83324470323946/client/wall.png) | [Download](results/improved/83324470323946/maps/Map-wall.zip) |
| [99394500587942](results/improved/99394500587942/maps/window.png) | South America tapers to a rocky bridge to Antarctica. The Atlantic is wide. | `/tp @s -4776020 67 -24458107` | [14 × 8](results/improved/99394500587942/client/wall.png) | [Download](results/improved/99394500587942/maps/Map-wall.zip) |
| [47688042966737](results/improved/47688042966737/maps/window.png) | A channel separates Europe from Africa. The southern ocean is open and Australia is missing. | `/tp @s -21523828 78 -28089371` | [10 × 5](results/improved/47688042966737/client/wall.png) | [Download](results/improved/47688042966737/maps/Map-wall.zip) |
| [3909790164713](results/improved/3909790164713/maps/window.png) | A wide Atlantic and a small, rocky Australia. South America connects to Antarctica. | `/tp @s -2681942 72 -15350710` | [11 × 6](results/improved/3909790164713/client/wall.png) | [Download](results/improved/3909790164713/maps/Map-wall.zip) |
| [7200836015157](results/improved/7200836015157/maps/window.png) | A pointed South America and a sandy Greenland. Australia is missing. | `/tp @s 7282505 68 1396857` | [12 × 6](results/improved/7200836015157/client/wall.png) | [Download](results/improved/7200836015157/maps/Map-wall.zip) |
| [68217542282885](results/improved/68217542282885/maps/window.png) | A channel between the Americas, a wide Atlantic and a rocky Australia | `/tp @s -16343111 139 -8906418` | [12 × 6](results/improved/68217542282885/client/wall.png) | [Download](results/improved/68217542282885/maps/Map-wall.zip) |
| [29231098129361](results/improved/29231098129361/maps/window.png) | A narrow Central America and a wide Atlantic. Australia is missing. | `/tp @s 15832385 71 -16095735` | [10 × 6](results/improved/29231098129361/client/wall.png) | [Download](results/improved/29231098129361/maps/Map-wall.zip) |
| [410357471375](results/improved/410357471375/maps/window.png) | Highest measured overlap. The Atlantic narrows to a strait, and Australia is missing. | `/tp @s -8524967 75 78037` | [10 × 5](results/improved/410357471375/client/wall.png) | [Download](results/improved/410357471375/maps/Map-wall.zip) |
| [3386486978868](results/improved/3386486978868/maps/window.png) | A sandy Greenland, a separate Australia and a short South America | `/tp @s 22814360 76 27028614` | [10 × 5](results/improved/3386486978868/client/wall.png) | [Download](results/improved/3386486978868/maps/Map-wall.zip) |
| [34046926861239](results/improved/34046926861239/maps/window.png) | Green Americas, orange Africa and Australia | `/tp @s 14937406 95 -24422930` | [12 × 6](results/improved/34046926861239/client/wall.png) | [Download](results/improved/34046926861239/maps/Map-wall.zip) |
| [46805830794963](results/improved/46805830794963/maps/window.png) | A desert coast with clear water between South America and Antarctica | `/tp @s 20812676 65 19919712` | [14 × 7](results/improved/46805830794963/client/wall.png) | [Download](results/improved/46805830794963/maps/Map-wall.zip) |
| [11101686429780](results/improved/11101686429780/maps/window.png) | Narrow Central America and snow along the southern shore. Australia is missing. | `/tp @s -24525442 72 5339025` | [11 × 6](results/improved/11101686429780/client/wall.png) | [Download](results/improved/11101686429780/maps/Map-wall.zip) |
| [25700892991913](results/improved/25700892991913/maps/window.png) | Africa and the long coast of Eurasia. South America is missing. | `/tp @s 22543310 83 -21199646` | [9 × 5](results/improved/25700892991913/client/wall.png) | [Download](results/improved/25700892991913/maps/Map-wall.zip) |
| [85822729842536](results/improved/85822729842536/maps/window.png) | A pointed North America and a broad Atlantic. Australia is missing. | `/tp @s -19218348 64 18667825` | [12 × 7](results/improved/85822729842536/client/wall.png) | [Download](results/improved/85822729842536/maps/Map-wall.zip) |
| [37179115896491](results/improved/37179115896491/maps/stitched.png) | A narrow isthmus and an island in Australia's position | `/tp @s -15927064 76 27561293` | [12 × 6](results/improved/37179115896491/client/wall.png) | [Download](results/improved/37179115896491/maps/Map-wall.zip) |
| [69802030074288](results/improved/69802030074288/maps/stitched.png) | Wide Atlantic and a distinct southern tip of Africa | `/tp @s 18174135 69 -14099056` | [16 × 8](results/improved/69802030074288/client/wall.png) | [Download](results/improved/69802030074288/maps/Map-wall.zip) |
| [95597816940325](results/improved/95597816940325/maps/stitched.png) | A clear Southern Ocean, a forested Antarctica and a chain of islands in place of Australia | `/tp @s -14048370 64 4783924` | [16 × 8](results/improved/95597816940325/client/wall.png) | [Download](results/improved/95597816940325/maps/Map-wall.zip) |

The [wider view of 37179115896491](results/windows/37179115896491/maps/stitched.png) shows more ocean above Eurasia and more of the southern coast. Its [14 × 8 wall](results/windows/37179115896491/client/wall.png) has a [separate save](results/windows/37179115896491/maps/Map-wall.zip).

Extract the `Earth-wall-…` folder from a download into your Minecraft `saves` directory. Open it in Singleplayer. You start on a viewing platform beside the maps. The platform and item frames are additions to the save. Generating the seed yourself gives you the natural terrain.

## Recreate the map walls

Each level 0 map covers 128 × 128 blocks. The finder reads the colors Minecraft saved and stitches the maps together in coordinate order, with north at the top.

For the first seed, I surveyed 1,536 × 768 blocks. The [central view](results/improved/21523034031740/maps/window.png) covers 1,284 × 642 blocks. The [wall](results/improved/21523034031740/maps/stitched.png) keeps all 66 maps that touch it, including the water north of the continents.

```bash
JAVA_OPTS="-Xmx6G -XX:ActiveProcessorCount=3" bash verify/run.sh surface-maps 21523034031740 6526144 -17895104 1536 run/survey
build/earthfinder wall-capture --from run/survey --window 6526120 -17895066 1284 --out run/strait
build/earthfinder wall-save run/strait
```

For another wall, replace the seed and the two sets of coordinates in those commands. Give each survey a fresh directory. The triples below are center X, center Z and width in blocks.

| Seed | Survey after the seed | View after `--window` |
|---|---|---|
| 29231098129361 | `15832384 -16095552 1536` | `15832354 -16095545 1204` |
| 6302142093029 | `6170048 -4462528 1536` | `6170097 -4462495 1232` |
| 38772207619420 | `4135232 -24347328 2048` | `4135184 -24347328 1624` |
| 97620863762783 | `-24895680 -6319936 2048` | `-24895624 -6319889 1776` |
| 83324470323946 | `28605632 15603520 1536` | `28605632 15603520 1536` |
| 99394500587942 | `-4776000 -24458048 2048` | `-4776026 -24458010 1700` |
| 47688042966737 | `-21523776 -28089344 1280` | `-21523797 -28089318 1176` |
| 3909790164713 | `-2681920 -15350720 1536` | `-2681986 -15350681 1380` |
| 7200836015157 | `7282496 1396928 1536` | `7282494 1396894 1312` |
| 68217542282885 | `-16343232 -8906432 1536` | `-16343231 -8906369 1284` |
| 410357471375 | `-8525120 78144 1536` | `-8525078 78091 1156` |
| 3386486978868 | `22814400 27028672 1536` | `22814360 27028628 1200` |
| 34046926861239 | `14937408 -24422912 1792` | `14937368 -24422866 1456` |
| 46805830794963 | `20812608 19919808 2048` | `20812636 19919753 1596` |
| 11101686429780 | `-24525504 5339008 1792` | `-24525452 5339039 1376` |
| 25700892991913 | `22543240 -21199697 988` | `22543240 -21199697 988` |
| 85822729842536 | `-19218624 18668032 1792` | `-19218638 18668023 1508` |
| 37179115896491 | `-15927104 27561408 2048` | `-15927104 27561408 1536` |
| 37179115896491, wider view | `-15927104 27561408 2048` | `-15927099 27561390 1696` |
| 69802030074288 | `18174144 -14099008 2048` | `18174144 -14099008 2048` |
| 95597816940325 | `-14048448 4783936 2048` | `-14048448 4783936 2048` |

You can also generate just the maps around a view with `wall-capture --seed 34046926861239 --window 14937368 -24422866 1456 --out run/small`. On this seed, the smaller survey changed 494 of the 1,059,968 pixels in the view. Both runs gave the same land overlap.

## How close is it?

Divide the land shared by the target and the Minecraft surface by the land on either map. Ice and tree canopies count as land. The central view of 21523034031740 scores 50.01% against the full Earth target. The central view of 34046926861239 scores 52.03%, or 45.87% with every tile on its wall included.

The [central view of 410357471375](results/improved/410357471375/maps/window.png) scored **57.65%**, the highest full overlap I've verified. Of the 217,634 pixels with land on either map, 125,476 have land on both. The [whole wall](results/improved/410357471375/maps/stitched.png) scores 45.33%. Run `build/earthfinder score results/improved/410357471375` to check the central view against the [saved survey](results/improved/410357471375/surface.npz).

For a wider Atlantic, try [29231098129361](results/improved/29231098129361/maps/window.png). Its [survey](results/improved/29231098129361/surface.npz) scored 57.63%.

To [maximize land overlap near a view](METHOD.md#maximize-land-overlap-around-a-window), add `--refine-radius 32` to a `wall-capture --from` command with `--window`. A higher overlap can hide a missing continent. Seed 25700892991913 scores 55.87% even though South America is underwater. The search also checks the direction of each coastline and the width of the seas between continents.
