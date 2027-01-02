# Make a film from neighboring Minecraft maps

Every shot is one north-up rectangle in a default Java Edition 26.4.1 world. The wall is four maps wide and three high. All twelve maps are at scale 0, so the picture covers 512 × 384 blocks. The camera can cut to a different location between frames. Nothing within a shot moves independently.

The search treats land as white and water as black. The finished film shows the colors from Minecraft. A coastline can trace a profile well and still lose small features such as fingers. Use the outline comparison to check the shape.

## Try a single location

Follow the [setup guide](START.md) and run these commands from the project root. The Java adapter starts the game in a temporary world. Give each batch a fresh output directory.

```bash
mkdir -p run/film/first
printf '1\t-18001728\t-23716608\n' > run/film/one.tsv
(
  cd run/film/first
  JAVA_OPTS="-Xmx6G -XX:ActiveProcessorCount=3" \
    bash ../../../verify/run.sh film-maps 6572 ../one.tsv "$PWD"
)
build/earthfinder film-still run/film/first/1 run/film/lake.png
```

The first column is an ID for the output folder. The last two are the center X and Z in blocks. To see the same view in game, use seed `6572` and open an empty map near the center of each tile. Explore each map completely. For column `c` from 0 to 3 and row `r` from 0 to 2, use these map centers.

```text
map X = wall X - 192 + 128 × c
map Z = wall Z - 128 + 128 × r
```

Each capture contains the seed and wall center, map IDs and centers, the game's color table and twelve files of 16,384 color indices. The renderer rejects incomplete, offset, repeated or unexplored maps. Keep the captures intact. To make another shot, supply a new center.

## Find locations for your video

The search needs an NVIDIA or AMD GPU and the [compiled GPU kernels](START.md). The video commands use FFmpeg with libass and libx264, plus jq. This example uses a 4:3 source at 30 frames per second.

```bash
mkdir -p run/film
ffmpeg -v error -i input.mp4 -an -vf 'fps=30,scale=64:48:flags=area,format=gray' \
  -f rawvideo run/film/guide.gray
bin=build/earthfinder
d=run/film
"$bin" film-keys "$d/guide.gray" 24 "$d/keys.gray"
"$bin" film-search "$d/keys.gray" 6572 0 2048 96 "$d/search.json"
"$bin" film-pick "$d/keys.gray" "$d/search.json" "$d/locations.tsv"
```

* `film-keys` starts with the first frame, then takes the pose farthest from everything chosen so far. It writes the zero-based frame numbers to `keys.gray.index`. Repeated frames do not consume extra slots.
* `film-search` takes a seed, starting region, number of regions and number of candidates to retain per pose. It shares terrain samples across 7,750 overlapping walls per region. At 16 × 12 samples a wall fits into three 64-bit words. The index groups walls by which maps are mostly land. The minimum number of mistakes implied by a group lets the search skip poses that cannot beat their current cutoff.
* `film-pick` checks those coordinates at 64 × 48 samples. It scores land, water, nearby edges and thin gaps. A temperature estimate lowers the rank of locations where ice may hide the coast. For a separate inspection, `film-probe CENTERS.tsv OUT.gray` takes rows of seed, X and Z. It also writes the low and high temperature estimates as pairs of little-endian floats in `OUT.gray.temperature`.

The first two searches estimate terrain. Only Java captures the final colors. Try a few poses before increasing the count. Generating the actual chunks takes most of the time.

## Hold a location across similar frames

```bash
mkdir run/film/captures
(
  cd run/film/captures
  JAVA_OPTS="-Xmx6G -XX:ActiveProcessorCount=3" \
    bash ../../../verify/run.sh film-maps 6572 ../locations.tsv "$PWD"
)
find run/film/captures -name center.txt -printf '%h\n' | sort > run/film/captures.txt
build/earthfinder film-compose run/film/guide.gray run/film/captures.txt 30 run/film/cut
bash verify/film-video.sh run/film/cut run/film/maps.mp4
bash verify/film-video.sh run/film/cut run/film/outline.mp4 input.mp4
```

Run a separate capture batch per seed. A list can contain folders from several batches. Each line names one complete view. Keep using the same working directory for relative paths.

The timeline compares the full guide with the maps that actually came back from Minecraft. Switching views costs 0.028 points. A backward pass selects the best sequence across the film. Several source frames can hold on the same location. Both silent exports put the seed and wall center in the bottom left. The optional third argument draws the outline of the supplied source over the same walls.

The output directory contains `frames.csv` with one-based frame numbers and scores on the 64 × 48 grid, `labels.ass` with caption times, `timeline.json` with zero-based wall indices, and `walls.txt` with the paths used for playback. Seed values in the JSON are strings to preserve all 64 bits.

For lossless access, `film-play DIR` writes uncaptioned RGB24 frames to standard output at 512 × 384. `film-pixels DIR` writes the 1,024-byte ARGB palette followed by one 512 × 384 array of color indices per distinct wall in timeline order. Both commands recheck the seed, center and map grid.

## Use a different seed on every frame

Choose this route when even a completely still scene must change worlds. Each frame gets its own seed, with no repeats anywhere in the film. Start with a short piece of the guide from the previous section.

```bash
d=run/film
bin=build/earthfinder
head -c $((3072 * 8)) "$d/guide.gray" > "$d/short.gray"
seq 0 7 > "$d/frames.txt"
"$bin" film-cast "$d/short.gray" "$d/frames.txt" 49001 12 128 "$d/jobs.tsv"
mkdir "$d/worlds"
JAVA_OPTS="-Xmx6G -XX:ActiveProcessorCount=3" \
  bash verify/run.sh film-seeds "$d/jobs.tsv" "$d/worlds"
while read -r frame; do printf '%s/worlds/%s\n' "$d" "$frame"; done \
  < "$d/frames.txt" > "$d/ordered.txt"
"$bin" film-sequence "$d/short.gray" "$d/ordered.txt" 30 "$d/unique"
bash verify/film-video.sh "$d/unique" "$d/unique.mp4"
```

`film-cast` compares all selected poses against the same landscape samples. The three numbers after the frame list are the first seed, seed count and regions per seed. In the example, seeds 49001 through 49012 compete for eight frames. The solver minimizes the total cost of the assignment. If two frames prefer the same world, it considers the alternatives for both before giving the seed to one.

At the first pass, a narrow arm or gap can fall between samples. The search splits the seeds into two groups. One group follows the majority color in each cell. The other keeps thin lines that cross the center of a cell. Both groups contribute candidates for the finer pass, which checks for a shoreline alongside each line.

Each job contains the zero-based frame index, seed, center X and center Z. Java starts a fresh world for each row, checks the seed and all twelve map centers and releases the temporary world after capture. The map files stay in the output folder.

For longer films, use groups of up to 256 frames. Give each group a separate range of seeds. A group can include frames from different scenes. Assemble the list of wall folders in playback order, one per source frame. `film-sequence` rejects missing or extra walls and repeated seeds across groups. It keeps the given order. Use `film-compose` only when holding shots or repeating seeds is acceptable.

## Search the whole film for small details

Use this route for a long film or for frames with arms, fingers and narrow gaps. It compares every frame with the same terrain in one pass, then gives each frame its own seed.

The guide is a 512 × 384 picture with one bit per pixel.

```bash
d=run/film
bin=build/earthfinder
ffmpeg -v error -i input.mp4 -an \
  -vf "fps=30,scale=512:384:flags=area,format=gray,lut=y='if(gte(val,128),255,0)',format=monob" \
  -pix_fmt monob -f rawvideo "$d/guide.mono"
"$bin" film-scan "$d/guide.mono" 1 8192 896 1024 "$d/hits.bin"
"$bin" film-match "$d/guide.mono" "$d/jobs.tsv" "$d/hits.bin"
```

`film-scan` takes the first seed, the number of seeds, the regions per seed and the number of walls to keep for each frame. Supply more seeds than frames. Use several hundred regions per seed, because each new seed costs about 46 ms of setup. On an RTX 2070 Mobile, 6,572 frames take about 0.5 ms per region. The example above searches 7,340,032 regions in about an hour.

The scan relies on how Minecraft builds terrain. Continents, erosion and ridges each add two stacks of noise, and every layer repeats after 256 cells. The layers with cells of 512 blocks or less fit in small tables that cover the whole world for one seed. The scan looks those up and computes only the broad layers. It leaves out small height variations, so about 6% of its samples differ from the full estimate. `film-match` checks the kept walls with the full estimate.

A good wall has about as much land as its frame. The scan sorts the walls in each region by land area, and each frame reads only those within 18 of its own 192 samples.

To continue a search or split it between computers, scan another range of seeds into a second file. Pass all of the files to `film-match`.

`film-match` scores four things:

* The share of narrow pixels, such as fingers and small gaps, that is missing or does not stand apart.
* Wrong pixels in the whole picture.
* Lost pixels of middle parts, such as a leg, a head or the gap between two people.
* Land or water with nothing of its color nearby in the guide.

It ranks the kept walls with 64 × 48 cells, then draws the best 48 for each frame with 256 × 192 cells and scores every pixel. To change how much the last three count, set `OVERALL`, `MIDDLE` and `STRAY` in the environment. They are percentages of the first one, and the defaults are 250, 80 and 100.

The picture may sit up to 8 pixels off in any direction. `jobs.tsv.drift` lists the frame and how far the picture moves right and down. If you draw an outline, keep it still and shift the map under it by the same amount the other way.

Walls with likely ice get a penalty. An auction then assigns the seeds. Pass `jobs.tsv` to `film-seeds` and the finished walls to `film-sequence`. Skip `film-refine` here, because its score gives more weight to large areas and can undo these choices.

White land in the picture can end up dark green or snowy. Add `--desert PERCENT` to prefer sand and badlands, which stand out from the sea.

```bash
"$bin" film-match --desert 40 "$d/guide.mono" "$d/jobs.tsv" "$d/hits.bin"
```

A wall that is too cool for desert pays PERCENT / 100 on top of its cost, and a partly warm wall pays less. At 0 or without the option, only the shape and ice count. Higher numbers give more sand and weaker shapes.

Searching more terrain improves the match slowly. In a test with 108 detailed frames, eight times as many regions lowered the mean cost from 2.90 to 2.69. That test used an earlier score.

### Search every wall in each world

`film-deep` looks at every possible wall of a world for one frame at a time, about 200 billion places. It needs an NVIDIA GPU with about 2.5 GB of free memory and [compiled kernels](START.md#use-an-nvidia-gpu). It reads the same guide, and `film-match` reads its hits.

```bash
"$bin" film-deep "$d/guide.mono" 20000000 8 8 2 256 any "$d/deep.bin"
"$bin" film-match "$d/guide.mono" "$d/jobs.tsv" "$d/deep.bin"
```

The arguments after the guide are:

* `FIRST_SEED`, the first world.
* `TRIES`, the worlds to search for each frame.
* `SHARE`, the frames that use each world. Sharing saves the setup of a new world. Keep it at or below `TRIES`, so there are at least as many seeds as frames.
* `BESIDE`, how many frames before and after also get a chance at the walls found. Neighbors in a film look alike. Use 0 when the frames are unrelated.
* `KEEP`, the walls to keep for each frame, up to 8,192.
* `any` or `hot`. `hot` skips walls whose center is too cool for desert. Use it together with `--desert`.

On an RTX 2070 Mobile, one frame in one world took 0.17 seconds with `any` and 0.12 seconds with `hot`, setup included. Each frame costs the same, so this suits short films and hard frames. `film-scan` compares all frames at once and gains on long films. In the test with 108 frames, two minutes of `film-deep` gave a mean cost of 2.56. Two minutes of `film-scan` gave 2.79. Both used an earlier score, and no comparison has been run on a whole film.

`film-match` takes hits from both searches in one call, and from several runs with different seeds. If it says that a frame has no seed left, run more seeds and pass the new file as well.

`film-deep` works out what to look for from the guide. To try other weights, pass `--pictures FILE` before the guide. The file holds 385 little-endian floats per frame. The [picture code](src/deep_picture.blood) describes them.

### Use zoomed-out maps

A hard picture needs more coast than a wall of unzoomed maps holds. `film-zoom` searches every wall of zoomed-out maps in a world. It needs an NVIDIA GPU, like `film-deep`.

```bash
"$bin" film-zoom 4 "$d/guide.mono" 30000000 20 10 12 48 400 "$d/zoom4.bin"
"$bin" film-zoom 2 "$d/guide.mono" 31000000 20 10 12 48 400 "$d/zoom2.bin"
"$bin" film-match "$d/guide.mono" "$d/jobs.tsv" "$d/zoom4.bin" "$d/zoom2.bin"
"$bin" film-draw "$d/jobs.tsv" "$d/drawn"
```

The first argument is the number of blocks on each side of a pixel: 1, 2, 4, 8 or 16. In the game, 2 is a map zoomed out once and 4 is a map zoomed out twice. `FIRST_SEED`, `TRIES`, `SHARE`, `BESIDE` and `KEEP` work as in `film-deep`. `FLOOR_PERCENT` is the lowest match worth drawing, in hundredths of a standard deviation. Use different seeds for each run.

`jobs.tsv` gets a fifth column with the zoom. `film-draw` reads it. The other film commands, `film-seeds` included, only take unzoomed walls.

On an RTX 2070 Mobile, one search took about 70 ms at zoom 4 and 97 ms at zoom 2 with both running at once. A film of 5,258 frames took 3 hours and 47 minutes to search, draw and encode.

Scores from the search are estimates. On the finished maps of that film, the whole picture matched within 0.4 points on average, and the narrow and middle parts within 1.6 points. Single frames can be much further off, so check the finished maps of frames that matter.

## Replace weak shots after Minecraft generates the maps

A small island or a village can break a silhouette even when the coastline matches. Use the finished maps to check the shape again. Put the original wall folders in playback order, then append any alternatives. Every folder needs its own seed. The first pass also works without alternatives.

```bash
d=run/film
bin=build/earthfinder
while read -r frame; do printf '%s/worlds/%s\n' "$d" "$frame"; done < "$d/frames.txt" > "$d/candidates.txt"
"$bin" film-refine "$d/short.gray" "$d/candidates.txt" "$d/choice"
"$bin" film-sequence "$d/short.gray" "$d/choice/selected.txt" 30 "$d/refined"
```

The solver matches whole walls to frames. It checks both sides of the coastline and measures how much of each solid region survives away from the boundary. It then tries nearby swaps to reduce flicker in areas where the guide holds still. A frame can lose at most 0.012 of its original shape score. Each selected world still appears just once.

Open `choice/selection.csv` to compare the old and new scores. The `chosen` column points to a one-based line in the candidate list. The edge score measures how often boundaries agree within one cell of the 64 × 48 grid. Accuracy counts every cell, so it can be high even when a small subject disappears.

Optional spare worlds help when a tree line or a frozen lake changes the shape in the actual maps. Add a seventh argument such as `"$d/spares.csv"` to `film-cast`. The table lists the best surviving center for each scored frame and unused seed. `fit` and `assigned_fit` are estimates for the spare and original location. Compare the actual captures before deciding which ones to replace.

To try a spare, copy the first four fields to a new tab-separated job list and run `film-seeds` in a fresh directory. Use each frame number and each seed at most once in that list. Append the new capture paths after the original set for `film-refine`.

## Draw walls without Minecraft

`film-draw` takes the same job list as `film-seeds` and writes the same wall folders, without starting the game. It needs tables from your server file. Make them once with `bash verify/run.sh draw-tables`. See [the verification notes](verify/README.md#tables-for-drawing-walls-without-the-game).

```bash
"$bin" film-draw "$d/jobs.tsv" "$d/drawn"
```

A third argument names another tables folder. Add `bare` after it to draw the terrain without structures, trees or plants.

Trees grow in a different order in each game run, so two captures of the same wall never match exactly. In a check on 12 walls with many different biomes, drawn walls differed from a game capture in 7.9% of pixels. Two game captures differed from each other in 8.3%. Without features, 0.05% of pixels differed.

Ocean monuments are not drawn. A wall with one shows open water there. To see which structures reach your walls, run `film-sites` with the job list and the tables folder.

## Inspect the maps offline

The player contains the native palette and every map pixel. Switch between terrain, outline and both views with the 1, 2 and 3 keys. Use the arrow keys to advance one frame and press G to select a map and read its individual center. The coordinates printed on the film always refer to the full wall.

This example uses the first eight source frames from the previous section. For a full film, remove `-frames:v 8` and use the matching timeline directory. The last argument to `film-player` is the one-based poster frame.

```bash
set -o pipefail
ffmpeg -v error -i input.mp4 -an -frames:v 8 \
  -vf "fps=30,scale=512:384:flags=area,format=gray,lut=y='if(gte(val,128),255,0)',format=monob" \
  -pix_fmt monob -f rawvideo - | \
  build/earthfinder film-player run/film/unique "Map film" 1 > run/film/player.html
```

The player reads one bit per guide pixel, most significant bit first. It checks the byte count against the timeline. Each raw wall download is a 512 × 384 PNG without the outline or caption.
