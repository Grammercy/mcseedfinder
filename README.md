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

[Verify a result](verify/README.md) · [Read the timings](BENCHMARKS.md)

<!-- repository-results -->

## Try a seed

![Seed 34046926861239 on 72 adjacent Minecraft maps](results/improved/34046926861239/maps/stitched.png)

Start with **34046926861239**. A narrow channel separates the two Americas. Across the Atlantic, the orange coastline tapers to a sandy cape. Australia sits on its own just above the southern coast. Asia is short, and most of Antarctica is warm.

Use **Java Edition 26.4.1** with the default Overworld and structures enabled. The teleports take you to dry ground near the center of each view. They require commands.

| Seed and view | What to look for | Teleport | In game | Save |
|---|---|---|---|---|
| [34046926861239](results/improved/34046926861239/maps/window.png) | Green Americas, orange Africa and Australia | `/tp @s 14937406 95 -24422930` | [12 × 6](results/improved/34046926861239/client/wall.png) | [Download](results/improved/34046926861239/maps/Map-wall.zip) |
| [25700892991913](results/improved/25700892991913/maps/window.png) | Africa and the long coast of Eurasia. South America is missing. | `/tp @s 22543310 83 -21199646` | [9 × 5](results/improved/25700892991913/client/wall.png) | [Download](results/improved/25700892991913/maps/Map-wall.zip) |
| [85822729842536](results/improved/85822729842536/maps/window.png) | A pointed North America and a broad Atlantic. Australia is missing. | `/tp @s -19218348 64 18667825` | [12 × 7](results/improved/85822729842536/client/wall.png) | [Download](results/improved/85822729842536/maps/Map-wall.zip) |
| [37179115896491](results/improved/37179115896491/maps/stitched.png) | A narrow isthmus and an island in Australia's position | `/tp @s -15927064 76 27561293` | [12 × 6](results/improved/37179115896491/client/wall.png) | [Download](results/improved/37179115896491/maps/Map-wall.zip) |
| [69802030074288](results/improved/69802030074288/maps/stitched.png) | Wide Atlantic and a distinct southern tip of Africa | `/tp @s 18174135 69 -14099056` | [16 × 8](results/improved/69802030074288/client/wall.png) | [Download](results/improved/69802030074288/maps/Map-wall.zip) |

The [wider view of 37179115896491](results/windows/37179115896491/maps/stitched.png) shows more ocean above Eurasia and more of the southern coast. Its [14 × 8 wall](results/windows/37179115896491/client/wall.png) has a [separate save](results/windows/37179115896491/maps/Map-wall.zip).

Extract the `Earth-wall-…` folder from a download into your Minecraft `saves` directory. Open it in Singleplayer. You start on a viewing platform beside the maps. The platform and item frames are additions to the save. Generating the seed yourself gives you the natural terrain.

## Recreate the first view

Each picture uses level 0 maps. One pixel covers one block. The finder reads the colors that Minecraft saved and places the tiles in coordinate order, with north at the top.

```bash
build/earthfinder wall-capture --seed 34046926861239 --window 14937368 -24422866 1456 --out run/cape
build/earthfinder wall-save run/cape
```

The [1,456 × 728 view](results/improved/34046926861239/maps/window.png) covers part of the [1,536 × 768 wall](results/improved/34046926861239/maps/stitched.png). The wall always keeps complete tiles.

I picked this view from a larger survey. Generating only the smaller area changed 494 map pixels in the view. Both runs measured the same land overlap. To use the original survey boundaries, run these commands instead.

```bash
JAVA_OPTS="-Xmx6G -XX:ActiveProcessorCount=3" bash verify/run.sh surface-maps 34046926861239 14937408 -24422912 1792 run/survey
build/earthfinder wall-capture --from run/survey --window 14937368 -24422866 1456 --out run/cape
build/earthfinder wall-save run/cape
```

## How close is it?

Divide the land shared by the target and the Minecraft surface by the land on either map. Ice and tree canopies count as land. The first view scores 52.03% against the full Earth target. Including every pixel on the wall gives 45.87%.

A higher overlap can hide a missing continent. Seed 25700892991913 scores 55.87% even though South America is underwater. The search also checks the direction of each coastline and the width of the seas between continents.
