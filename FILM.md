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

The search needs NVIDIA CUDA and the [compiled GPU kernels](START.md). The video commands use FFmpeg with libass and libx264, plus jq. This example uses a 4:3 source at 30 frames per second.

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
