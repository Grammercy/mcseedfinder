# How Earthfinder locates a shape

Earthfinder searches for a north-up rectangle in one vanilla Java Edition world. Its inputs are a signed seed and a land mask. Its output is a center X, center Z, and width in blocks. The height is half the width. The search can also choose seeds by examining their noise offsets.

## Locate the 66-map coastline

```bash
build/earthfinder --seed 21523034031740 --grid 20 --columns 16 --fraction 0.00089 --beam 320 --out run/strait-search
```

With the seed fixed, the first estimate on both CPU and CUDA was X 6526094, Z −17895046 at a width of 1,244 blocks. The [map wall](README.md#recreate-the-map-walls) uses a slightly wider view to keep the northern shores in frame. Use the capture commands in the README to generate the wall.

## Recover a coordinate from two patches

Minecraft Java 26.4.1 uses two stacks of Perlin noise for continentalness. Each stack repeats in the unshifted model. The longest wavelengths share a convenient ratio. If `m` is the grid resolution, both stacks have the same sample spacing.

```text
P = 2048 × 256 = 524288 blocks
Q = P × 331 / 337
spacing = P / (337 × m) = Q / (331 × m)
```

At `m = 15`, one period covers 5055 cells in the first stack and 4965 in the second. The solver computes each tile once per seed and resolution. It can reuse those tiles for several candidate sizes.

Suppose the target resembles a patch at index `a` in the first tile and a patch at `b` in the second. A world coordinate `g` in cell units must satisfy both congruences on each axis.

```text
g ≡ a  (mod 337m)
g ≡ b  (mod 331m)
```

The two indices must have the same remainder modulo `m`. Substituting `g = a + 337m × k` gives a congruence for `k`. The inverse of 337 modulo 331 is −55.

```text
k = (−55 × ((b − a) / m)) mod 331
g = a + 337m × k
cycle = 337 × 331 × m
```

[The coordinate code](src/phase.blood) chooses the signed representative nearest zero. A patch of even length is centered half a cell before the index. An odd-length patch is centered on the index.

[The pairing code](src/selection.blood) groups peaks by the remainders on both axes. Within a group, the difference between the integer quotients equals `(b − a) / m`. That lets the solver compute two positions on the period circle once per peak.

```text
A = a + 337m × ((55 × floor(a / m)) mod 331)
B =     337m × ((55 × floor(b / m)) mod 331)
```

The shortest distance between A and B is the absolute value of the signed coordinate. The solver checks eight candidate distances at a time with integer SIMD. It reconstructs signed coordinates for the surviving placements. [The join tests](src/lift_tests.blood) compare both the membership and order against direct lifting.

This identity holds for the two sampled fields. Minecraft shifts its lookups, interpolates density, places aquifers, and generates structures and vegetation. The finished Overworld has more detail than the model predicts.

## Select patches and improve their fit

[The target builder](src/target.blood) downsamples the land mask. For Earth, it assigns weight to landmarks and neighbouring seas. For a custom mask, it detects enclosed water so that holes in a ring affect the score.

A covariance-weighted filter reduces the influence of broad, smooth slopes. The search correlates the filter with each tile. It penalizes high variance and a mean far from the estimated coast. The standard cutoff retains roughly 0.053% of each tile.

A stratified sample sets the cutoff. A second, smaller sample helps choose a pivot for the quantile calculation. The solver examines every value in the first sample and falls back to a full partition if the pivot misses the requested tail. This shortcut preserves the quantile, including ties.

On CUDA the first pass evaluates only the points in the stratified sample. Once the cutoff is known, each thread scores four adjacent positions and tests them against the cutoff. Groups of eight threads pack the 32 results into one word. The final group leaves unused bits at zero. The CPU reads these words in order, so tied positions retain their original order. [The tests](src/mask_tests.blood) compare the sample and every bit of the mask with a dense score map.

The calibrated search needs only continentalness when it pairs two patches. It stores one number per cell. The full search also needs erosion and ridges, so it keeps the four-channel layout.

The solver pairs compatible peaks and reads Minecraft's Overworld offset spline from the cached server JAR. It estimates the combined effect of continentalness, erosion, and ridges. [Refinement](src/search.blood) tries small moves and scale changes at increasing resolution. The final rank also considers continent coverage, so the first result can have a lower raw overlap than a later result.

The CPU implementation uses Blood tasks and SIMD. It caches each axis's fractional coordinates and groups rows that use the same gradients. The NVIDIA backend compiles [the shared work items](src/field.blood) through Blood's LLVM output and the NVPTX backend. [The adapter](src/ptx.blood) binds thread indices, lengths, and device traps. [The runtime](src/driver.blood) loads the driver dynamically.

## Reuse terrain across nine centers

[`--sweep`](src/sweep.blood) checks the original center and the eight centers one cell away. In the fast Earth search, the first terrain estimate covers 26 × 13 cells. Each of the nine views reads a 22 × 11 rectangle from this estimate. That takes 338 terrain samples per location. Estimating the nine rectangles separately would take 2,178.

The [scoring kernel](src/field.blood) reads the rows at the pitch of the larger image. It stops coastline comparisons at the edge of each rectangle so land outside a view cannot affect that view's edge score. Equal scores keep the original center. The fast search carries up to 148 distinct centers into the next step by default. It tries the original width and two alternatives, 6.5% wider and 6.5% narrower. The strongest 68 proceed to the usual refinement at 32 cells across.

For a custom PNG, the sweep reads 24 × 12 rectangles from a 28 × 14 estimate. It keeps up to 128 centers for the width check. The default patch fraction is 0.00078 and the beam is 1,512. Explicit values of `--fraction` and `--beam` take precedence.

## Choose seeds from offsets

[The signature](src/signature.blood) describes how the octave offsets line up before the solver constructs a tile. `plan` evaluates these signatures in a deterministic pool. The pool size counts inexpensive offset evaluations. Only the selected seeds advance to the inverse search.

The Earth selector uses 59 features and six fitted outputs. [The predictor](src/selector.blood) combines those outputs with physical priors. It alternates objectives to explore profiles that a single rank would omit. The included [selector](data/selector.npz) comes from the earlier 160,000-observation Earth fit. [The training code](src/train.blood) fits the same model from numeric observations. The analytic route uses the target without a trained selector.

The calibrated pass uses [28 filters](data/filters.npz) covering seven widths and four climate modes. [Calibration](src/calibration.blood) derives them from empirical covariance data. A normal hunt also retains some proposals from less common grid settings. A small polar bonus favours ice or snow in the correct places. Training chooses one observation per seed using the unbonused land objective.

The [adaptive search](src/adapt.blood) advances the start index by the pool size times the number of rounds per cycle. Each cycle saves its orders, estimates, observations and next model. A resumed run rebuilds the same sequence from its checkpoints. The selector can learn trends in these observations, but its score on previously selected seeds is an optimistic estimate of future performance.

The `screen` command keeps separate lists for overlap, balanced continents, the Australian mainland, Greenland, and the polar regions. It alternates among those lists and sends a seed to Minecraft at most once per shortlist. Ocean ice can improve a land score without improving a continent. The regional shortlist penalizes this effect.

With `--refine`, the finder fits two more grids of 92 and 128 columns and projects a 264 × 132 surface. It measures each region's dominant piece of land. A candidate for island Australia must cover over 55% of the footprint on one piece, occupy less than 3.2% of the map, and avoid the map edges. The additional queues favour clear oceans and separate landmasses. A dedicated queue keeps the raw overlap leaders even if their geography is poor.

These filters can discard promising combinations. A better seed can exist in an unselected part of the pool, at another grid resolution, or elsewhere in the same world. The result is the best measured candidate so far.

## Learn which patches make a clear shoreline

`hunt --shorelines` changes the first filter on each noise tile. It leaves seed selection, coordinate reconstruction and scoring alone. For widths 12, 14, 16 and 18, the search mixes 90% of the [learned filter](data/shorelines.npz) with 10% of the usual climate filter. Other widths use the usual filter.

I ranked 6,700 views by the shape and placement of their coastlines. [Training](src/shoreline_fit.blood) kept 4,523 views between 1,040 and 1,850 blocks wide, reserving seeds divisible by seven. For each view the fitter recovers both noise patches at the same coordinates. Each patch contributes the first five octaves of one stack. A view at zero-based rank `k` among `N` views carries weight `1 / (1 + 1.75 k / N)`.

The fitter estimates a mean patch and a covariance matrix from those observations. It mixes 67% of that covariance with 33% of the background covariance, adds 0.001 to the diagonal and solves the resulting linear system with the mean patch on the right. It removes the mean of the filter coefficients and normalizes their absolute sum to one. The four filters take 2,556 bytes together.

To reproduce the fit, extract the [ranked frames and background matrices](results/blood/measurements/shoreline-training.zip) from the repository. To try another ranking, replace `views.json` with the `recognition.json` from an Earth search.

```bash
unzip -q results/blood/measurements/shoreline-training.zip -d run/training
build/earthfinder calibrate run/training --shorelines run/training/views.json --out run/shorelines.npz
cmp data/shorelines.npz run/shorelines.npz
```

The [Java comparison](BENCHMARKS.md#how-much-does-the-shoreline-filter-change) measures how much this helped and where it cost open water.

## Compare neighboring noise samples

`hunt --quadratic` starts with the same seed schedule and the same four filters as `--shorelines`. The first pass keeps about four times as many patches from each tile. A [second pass](src/quadratic.blood) ranks these patches and sends the top quarter, including ties, to the coordinate join. Both passes run on CPU or CUDA. Other widths use the regular search.

The extra score depends on how nearby values vary together. For each cell, the [kernel](src/field.blood) reads four coefficients. They weight the sample, its square, its product with the previous sample in row order, and its product with the sample one row above. The previous sample at a row break is the last value in the preceding row. The score gives 65% weight to these terms and 35% to the original correlation, mean and variance terms.

The [fitter](src/quadratic_fit.blood) uses the same ranked views as the shoreline filter. It samples each view at its final center and at the nearest center on the search grid. In a 14 × 7 patch, X falls between two columns and Z falls on the middle row. The 18 × 9 patch has the same arrangement. It also takes three background patches per side at random offsets within 25,000 blocks of the view on each axis. The random stream starts at seed 987123 for each width.

The fitter estimates a Gaussian density for each group and uses zero as the background mean. It mixes 85% of the positive covariance with 15% of the background covariance, then adds 0.001 to the diagonals of that mixture and the background matrix. The log density ratio contains a product for every pair of cells. To fit the shorter formula above, the fitter projects the dense matrix onto the three products per cell using the background covariance. It then adjusts the linear coefficients to preserve the gradient at 85% of the mean positive patch. The [four filters](data/quadratic.npz) store four numbers per cell and take 7,555 bytes in total.

To reproduce that file with the training data extracted above, run

```bash
build/earthfinder calibrate --quadratic run/training/views.json --out run/quadratic.npz
cmp data/quadratic.npz run/quadratic.npz
```

## Compare coastlines

During the inverse search the solver samples pairs of points a short distance apart. Let `t` be the change in land probability between the two target points, and `p` the same change in the candidate. Each pair contributes `2tp − 0.68p²` before normalization. The first term rewards a coast facing the right way. The second charges for a coast where the target has open water. The [filter](src/edge_loss.blood) combines the linear terms once. The [device code](src/field.blood) measures the remaining squared differences as it scores each candidate.

At this stage the solver also checks the land and water around six continents. An empty South Atlantic can otherwise look like a good match when South America is missing. The last estimate combines two distances across the coast with a check on each major continent's shape. A polar bonus can break a close tie.

[The preview cache](src/sketch_cache.blood) stores 64 × 40 one-byte samples per location. The original search frame occupies the middle 56 × 28 cells. The margin lets the finder move the frame or change its width without computing the noise again.

[The outline test](src/rays.blood) packs each row into a 64-bit integer. With `--rays 2`, it compares points two cells to either side of a pixel, first horizontally and then vertically. A crossing counts when exactly one endpoint is land. A match requires a crossing at the same position in the target, with the land on the same side.

The outline score is twice the matching crossings divided by the total crossings in both images. This penalizes extra edges as well as missing ones. The initial rank gives 68% to this score, 24% to clear water away from the target coast and 8% to land overlap. On Earth, the default mix then gives a quarter of the combined rank to [continental landmarks](src/iconic.blood). Each landmark pairs a land patch with nearby water, so a large blob loses points for filling the Gulf of Guinea or the Atlantic.

The [detailed pass](src/coast.blood) compares the direction of exterior coastlines at four resolutions. It checks the water between continents separately. A high outline rank can go to a seed with less land overlap. The two numbers answer different questions.

## Predict the waterline

For the short list in `recognize --sea-level`, the [sampler](src/sea_kernel.blood) asks whether the top block below sea level, Y 62, is likely to be solid. Each point uses the same four-block horizontal grid as the sparse Java check. Two noise fields shift the point before the continentalness, erosion and ridge lookups.

The game stores splines for terrain offset and steepness in its world generation data. The [lookup tables](src/depth.blood) include two versions of the steepness factor because the sign of the ridge value matters. Where the terrain is close to sea level, the sampler adds the three-dimensional terrain noise on the Y 56 and Y 64 planes. It weights those densities by ¼ and ¾ respectively. Farther inland or offshore it can skip this step.

These estimates can still miss caves and small changes in the coast. They also leave out trees, ice, structures and the final surface blocks. [The comparison with Minecraft](BENCHMARKS.md#predicting-land-at-sea-level) measures errors in base terrain. Only a finished survey can tell you what appears on a filled map.

## Compare the reference and the world

The target is a 1024 × 512 equirectangular raster of [Natural Earth 110m land](https://www.naturalearthdata.com/downloads/110m-physical-vectors/110m-land/). The repository includes the public-domain source archive. [The rasterizer](src/geography.blood) checks its digest, reads the shapefile, and produces the masks.

Land overlap is intersection over union. It counts shared land pixels and divides by all pixels marked as land on either map. A correct empty ocean adds nothing. Plain pixel accuracy appears separately in the evidence.

**Full overlap** uses 524,288 pixels. **Visible overlap** uses the same 478,302 pixels in every comparison. A gold line covers the other pixels in the original reference. The [classification mask](data/reference-mask.png) preserves the land decision and all four color thresholds used to estimate how much the line hides. [The baseline](src/baseline.blood) gives 39.48% visible overlap. The surface under the line is unknown.

| Stage | What the score measures |
|---|---|
| Proposal | A noise approximation at a candidate location. |
| Sparse Java probe | Samples of base terrain on a regular grid. A probe refits the viewport at that spacing. |
| Base survey | Every column of Minecraft base terrain in the refitted frame. The main mask uses solid land at sea level. |
| Finished survey | Every surface column of every intersecting FULL chunk. A column counts as land when its highest non-air block has no water fluid. |

[The fitter](src/fit.blood) maximizes land overlap across the whole target. It uses a mixed-radix Fourier transform to test translations and an integral image to count land inside each rectangle. Coarse passes bracket the width, then finer passes return to block resolution. The reference's gold line never determines the crop.

The finished survey includes ice and tree canopies. The regional report separates exposed ice, snow, and other materials. It labels eight-connected land at block resolution before it samples the footprint of each region. A component that touches the rectangle edge may continue outside the map.

## Judge every continent in tens of thousands of places

`world-scan` starts from the same noise pairs as `hunt` but draws far more of them. The older search draws a few hundred places per seed. This one draws 4,000 for each of four widths.

Every noise layer repeats after 256 cells, so a few tables per seed hold all the noise a view needs. [The kernel](src/globe_kernel.blood) reads the tables and returns 16 land bits at a time. A view is first drawn with 32 × 16 cells, and the best are moved, resized and drawn again with 64 × 32.

[The score](src/globe.blood) looks at each continent on its own. It counts the land found there and the false land in the sea around it, and squares what is missing. That keeps a good Eurasia from hiding a missing Australia. It adds land overlap, coast that faces the right way, and 17 small places such as India and the Gulf of Mexico. The finer pass also charges for a continent in pieces, for two continents joined by land, and it drops views with frozen seas.

```bash
build/earthfinder world-scan 10000000 7000 4000 2 run/worlds.tsv
sort -g run/worlds.tsv | head -40 | cut -f2- > run/views.tsv
bash verify/run.sh draw-tables
build/earthfinder world-draw run/views.tsv run/maps
```

The arguments are the first seed, the number of seeds, places per width, and views to keep per seed. The output lists cost, seed, center X, center Z and width, and a lower cost is better. `world-draw` draws the maps without running Minecraft. It needs the tables from `verify/run.sh draw-tables` once.

## Look at every wall in a world

`film-deep` compares a picture with every wall of a world in about a fifth of a second. Two facts make that possible.

Land depends mostly on continent noise, which adds two stacks. The first stack repeats every 524,288 blocks. The second is the same kind of noise shrunk by 331/337, so it repeats a little sooner. If a picture is matched by a weighted sum over 16 × 12 cells, the match of a wall is the match in the first stack plus the match in the second. Each part needs one table that covers the whole world.

The world holds 115 repeats of the first stack in each direction. Moving one repeat in the first stack always moves the same distance in the second. So for each row, the best of the 115 north-south repeats can be worked out once. [The kernels](src/deep_kernel.blood) do this by joining the table with a moved copy of itself, which doubles the number of repeats covered each time. After seven steps, each place holds the best score and the repeat it came from. That leaves 115 lookups for every place in the first table.

Walls with a good match are drawn with 16 × 12 cells, rivers included, and compared with the frame. Up to 16,384 of them are drawn again with 64 × 48 cells from the full terrain estimate. Those drawings get a score like the one in `film-match`, without the middle parts.

`film-zoom` does the same for zoomed-out maps. Each cell of the picture is then wider, so [its kernels](src/zoom_kernel.blood) use the mean of the noise in every cell. They also read the rivers in the rough drawing and leave them out of mountains.

Far out at sea, the lowest continents rise above the water again and carry mushroom islands. The drawings take continents below -1.02 from a separate height curve, because the usual table stops there.

Some walls are missed. The fold keeps only the best of the 115 north-south repeats in each column. The rough drawing leaves out erosion.

A plain sum of land minus water would mostly measure large shapes, because neighboring cells say nearly the same thing. [The picture code](src/deep_picture.blood) solves for weights with the known covariance of the noise, so an arm beside a body also counts. Cells with narrow parts get more trust.

## Search complete map walls

A level-zero map covers 128 × 128 blocks. Its northwest corner lies at −64 plus an integer multiple of 128 on each axis. A two-to-one rectangle of whole maps therefore has a width divisible by 256.

The first noise period is exactly 4,096 maps wide. For a given patch on the first tile, the second patch can only move the result by a whole number of those periods. This preserves the distance to the nearest map boundary. [The coordinate join](src/wall_search.blood) rounds the width and aligns each axis on the first tile, then adds the periods selected by the second tile. This works at negative coordinates too.

Rounding the center to a map boundary can move it by 64 blocks on each axis. That is less than one noise sample even on the finest supported grid. For calibrated patches under 32 columns wide, [the pairing step](src/field.blood) uses bilinear interpolation at the new center. The first patch determines the shift, so the finder can interpolate it once. The second patch includes a border one cell wide and can take a different shift for each pairing.

This changes which pairs reach the shortlist. The final search still samples the wall at its actual position and width. A 32-column patch uses all of the available border, so the first comparison keeps the original center. Custom masks and `--thorough` also keep the original comparison.

With `--wall`, the solver removes duplicate rectangles and ranks the remaining walls at increasing resolutions. The usual refinement tries 27 nearby positions and sizes at each step. Small changes would cut through map tiles, so this search spends that time comparing distinct walls. Each pair proposes its nearest aligned rectangle. A better view can still lie one map over. [The second pass](src/aligned.blood) in `recognize --wall` checks nearby alignments in the stored previews.

## Keep the coast inside the map wall

On seed 21523034031740, the fitted view began seven blocks inside a row of maps. The resulting 11 × 5 wall cut through North America. Moving eight blocks north crossed a tile boundary and added a row of 11 maps above the northern coast. The automatic view covers 1,236 blocks across and measures 53.29% overlap. The hand-picked 1,284-block view in the gallery uses the same tiles.

After fitting the view, [`--fit-window`](src/wall_fit.blood) checks land at the north edge of the complete wall and the northern four fifths of both sides. It skips the southern edge because Antarctica reaches it. It counts a border pixel when there is also land two blocks inward.

The fitter tests the nearest shifts that would add or remove a column or row. Each axis can move by up to 4% of the view width, capped at 72 blocks. A shift must reduce the share of the border occupied by land and pass another check at the full reference resolution. A loss of more than three percentage points of overlap on the map colors disqualifies it. The view keeps its original width.

In 28 saved surveys the check moved five windows. On those five, the mean share of the measured border occupied by land fell from 12.31% to 5.24%. Mean full overlap in the five windows fell from 50.87% to 50.54%. These measurements use the map colors for the border and finished terrain for the overlap.

## Maximize land overlap around a window

[`--refine-radius R`](src/registration.blood) searches a finished survey. It shifts the center by up to `R` blocks on each axis. It tries widths within `2R` blocks of the requested width, in steps of four. The radius can be 0 through 128. Every view must fit inside the survey.

At a fixed width, moving the center one block moves every sampled source pixel one block. For a group of four by four adjacent centers, each target pixel reads from a four by four square on the ground. That gives two bounds.

* Count a possible hit wherever the target calls for land and the square contains at least one land block.
* Count an unavoidable extra wherever the target calls for water and the square contains only land.

The best possible overlap in the group is at most `possible hits / (target land + unavoidable extras)`. If this cannot improve the current score, the search skips the group. The remaining windows use the same 1,024 × 512 sampling grid and surface rule as `score`. The search packs land runs into 64-bit words and counts intersections with a population count.

The requested view wins a tie. Otherwise the first maximum in ascending width, X and Z order wins. The guarantee covers just this neighborhood. A different location or seed can still do better.

## Check the gaps between continents

An ocean can match most of its target pixels and still have a land bridge across it. [The ocean check](src/passages.blood) measures each pixel's distance to land. It follows four-connected water paths that move forward or sideways through each corridor. Each path gets the distance to land at its narrowest point. The best path sets the reported radius. Zero means the corridor is blocked under this rule.

| Corridor | Start and end on the 1024 × 512 map | Allowed sideways range | Bonus cap |
|---|---|---|---:|
| Atlantic | Rows 116 through 401 | Columns 350 through 517 | 0.013 |
| Southern Ocean | Columns 356 through 959 | Rows 380 through 463 | 0.007 |
| Indian Ocean | Rows 254 through 398 | Columns 622 through 834 | 0.004 |

The bonuses reach their caps at radii of 32, 14, and 30 reference pixels respectively. They affect the order of Earth probes and confirmed candidates. Neither the crop nor the reported overlap includes these bonuses. The radii describe the sampled map. Verify a channel at block resolution before trying to sail through it.

## Reproduce a result

The [verification guide](verify/README.md) covers the raw files, coordinate conventions, and checks. Historical results retain the original metrics and experiment records. The earlier 784-seed experiment can be reconstructed with `shortlist`. The newer learned search uses a separate schedule.
