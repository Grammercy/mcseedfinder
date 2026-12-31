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

Use **Java Edition 26.4.1** with the default Overworld and structures enabled. Turn on commands for the teleports below. Each location is far from spawn.

| Seed | What to look for | Teleport | Map wall |
|---|---|---|---|
| [25700892991913](results/improved/25700892991913/maps/window.png) | Africa and the long coast of Eurasia. South America is missing. | `/tp @s 22543310 83 -21199646` | [9 × 5](results/improved/25700892991913/client/wall.png) |
| [37179115896491](results/improved/37179115896491/maps/stitched.png) | Two Americas, a narrow isthmus and an island in Australia's position. | `/tp @s -15927064 76 27561293` | [12 × 6](results/improved/37179115896491/client/wall.png) |
| [69802030074288](results/improved/69802030074288/maps/stitched.png) | A wide Atlantic and a distinct southern tip of Africa. The northern land reaches the edge. | `/tp @s 18174135 69 -14099056` | [16 × 8](results/improved/69802030074288/client/wall.png) |

![Seed 37179115896491 shown on 72 adjacent Minecraft maps](results/improved/37179115896491/maps/stitched.png)

The [wider view of the Americas](results/windows/37179115896491/maps/stitched.png) adds a strip of ocean above Eurasia and more of the southern coast. The [in-game wall](results/windows/37179115896491/client/wall.png) holds 14 × 8 maps. The [best 2:1 crop](results/windows/37179115896491/maps/window.png) is 1,696 × 848 blocks, centered at X −15,927,099 and Z 27,561,390. Land overlap with Earth rises from 48.61% on the smaller wall to 53.96% in this crop.

Each picture uses normal level 0 maps. One pixel covers one block. The finder reads the map colors that Minecraft saved and places the tiles in coordinate order, with north at the top. The [full grid for 25700892991913](results/improved/25700892991913/maps/stitched.png) extends past the 988 × 494 block search area.

## Open a map wall

Download a save and extract its `Earth-wall-…` folder into your Minecraft `saves` directory. Open the world in Singleplayer. You start on a viewing platform beside the maps. The platform and item frames are additions to the save. Generating the seed yourself gives you the natural terrain.

[25700892991913](results/improved/25700892991913/maps/Map-wall.zip) · [37179115896491](results/improved/37179115896491/maps/Map-wall.zip) · [37179115896491 wide](results/windows/37179115896491/maps/Map-wall.zip) · [69802030074288](results/improved/69802030074288/maps/Map-wall.zip)

## How close is it?

A high overlap can hide a missing continent. The search also checks the direction of each coastline and the width of the seas between continents. None of these seeds reproduces Earth exactly.

To measure overlap, divide the land shared by the target and the Minecraft surface by the total land on either map. On the full Earth target, the three locations above score 55.87%, 48.61% and 45.64% in table order. The surface test counts ice and tree canopies as land. The map pictures use Minecraft's own colors.
