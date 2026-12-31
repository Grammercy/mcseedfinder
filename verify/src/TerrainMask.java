import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntConsumer;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.QuartPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.context.ContextMap;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterLists;
import net.minecraft.world.level.biome.NoiseBiomeResolver;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.dimension.BuiltinDimensionTypes;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.NoiseColumn;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.Noises;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.synth.NormalNoise;

public final class TerrainMask {
  static final PrintStream OUT = System.out;
  static final PrintStream ERR = System.err;
  static final int CHUNK = 16;
  static final int NOISE_CELL_XZ = 4;

  static final int CHUNK_MODE_MAX_STRIDE = 2;
  static final int SAMPLE_GROUP = 8;
  static final int MAX_GROUP_STRIDE = 24;

  enum Kind {
    WATER(0, "water"),
    LAND(255, "solid_at_sea_level"),
    DRY_BELOW_SEA(128, "dry_below_sea_level"),
    OTHER_FLUID(128, "other_fluid");

    final byte pgm;
    final String label;

    Kind(int pgm, String label) {
      this.pgm = (byte) pgm;
      this.label = label;
    }
  }

  enum Preset {
    DEFAULT("default", NoiseGeneratorSettings.OVERWORLD),
    LARGE_BIOMES("large_biomes", NoiseGeneratorSettings.LARGE_BIOMES);

    final String id;
    final ResourceKey<NoiseGeneratorSettings> settings;

    Preset(String id, ResourceKey<NoiseGeneratorSettings> settings) {
      this.id = id;
      this.settings = settings;
    }

    static Preset parse(String s) {
      for (Preset p : values()) if (p.id.equals(s)) return p;
      throw new IllegalArgumentException("preset must be default or large_biomes, got " + s);
    }
  }

  record Window(long seed, Preset preset, int centerX, int centerZ, int width, int stride) {
    Window {
      if (stride < 1 || width < 2 * stride || width % (2 * stride) != 0)
        throw new IllegalArgumentException("width must be a positive multiple of 2*stride");
    }

    int cols() { return width / stride; }
    int rows() { return width / 2 / stride; }
    int minX() { return centerX - width / 2; }
    int minZ() { return centerZ - Math.floorDiv(width / 2, 2); }
    int sampleX(int i) { return sample(minX() + i * stride); }
    int sampleZ(int j) { return sample(minZ() + j * stride); }

    private int sample(int pixelMin) {
      int centre = pixelMin + stride / 2;
      return stride % NOISE_CELL_XZ == 0 ? Math.floorDiv(centre + 1, NOISE_CELL_XZ) * NOISE_CELL_XZ : centre;
    }

    boolean chunkMode() { return stride <= CHUNK_MODE_MAX_STRIDE; }
  }

  record Outputs(Path mask, Path heights, Path biomes) {}

  static final class Terrain {
    final NoiseBasedChunkGenerator generator;
    final MultiNoiseBiomeSource biomeSource;
    final RandomState random;
    final LevelHeightAccessor levelHeight;
    final DensityFunction finalDensity;
    final Aquifer.Config aquifers;
    final Aquifer.FluidPicker fluidPicker;
    final int seaLevel;
    final List<String> biomePalette;
    final Map<String, Integer> biomeIndex = new HashMap<>();

    Terrain(HolderLookup.Provider registries, long seed, Preset preset) throws ReflectiveOperationException {
      Holder<NoiseGeneratorSettings> settings = registries.lookupOrThrow(Registries.NOISE_SETTINGS).getOrThrow(preset.settings);
      biomeSource = MultiNoiseBiomeSource.createFromPreset(
          registries.lookupOrThrow(Registries.MULTI_NOISE_BIOME_SOURCE_PARAMETER_LIST).getOrThrow(MultiNoiseBiomeSourceParameterLists.OVERWORLD));
      generator = new NoiseBasedChunkGenerator(biomeSource, settings);
      DimensionType overworld = registries.lookupOrThrow(Registries.DIMENSION_TYPE).getOrThrow(BuiltinDimensionTypes.OVERWORLD).value();
      levelHeight = LevelHeightAccessor.create(overworld.minY(), overworld.height());
      random = RandomState.createForGenerator(registries.lookupOrThrow(Registries.NOISE), seed, generator, levelHeight);
      finalDensity = settings.value().noiseRouter().finalDensity();
      aquifers = settings.value().aquifers().orElse(null);
      var picker = NoiseBasedChunkGenerator.class.getDeclaredField("globalFluidPicker");
      picker.setAccessible(true);
      var supplier = (Supplier<?>) picker.get(generator);
      fluidPicker = (Aquifer.FluidPicker) supplier.get();
      seaLevel = generator.getSeaLevel();
      biomePalette = biomeSource.possibleBiomes().stream().map(Holder::getRegisteredName).sorted().toList();
      for (String name : biomePalette) biomeIndex.put(name, biomeIndex.size());
    }

    int maxBlockY() { return levelHeight.getMinY() + levelHeight.getHeight(); }

    NoiseChunk noiseChunk(int sizeXZ, int minX, int minY, int minZ) {
      return noiseChunk(sizeXZ, sizeXZ, minX, minY, minZ, 1);
    }

    NoiseChunk noiseChunk(int cols, int rows, int minX, int minY, int minZ, int step) {
      var volume = new DensityVolume(cols, maxBlockY() - minY, rows, minX, minY, minZ, step, 1, step);
      return new NoiseChunk(random, volume, ContextMap.EMPTY, finalDensity, aquifers, fluidPicker);
    }

    NoiseColumn baseColumn(int x, int z) { return generator.getBaseColumn(x, z, levelHeight, random); }

    NoiseBiomeResolver biomeResolver() {
      return biomeSource.createResolver(random.createClimateSampler(SamplerContext.builder().enableCaches().build()));
    }

    Kind kind(NoiseColumn column) {
      if (column.findTopSolidBlockY() >= seaLevel - 1) return Kind.LAND;
      BlockState top = column.getBlock(seaLevel - 1);
      if (top == NoiseColumn.AIR) return Kind.DRY_BELOW_SEA;
      return top.is(Blocks.WATER) ? Kind.WATER : Kind.OTHER_FLUID;
    }
  }

  static final class Raster {
    final Window window;
    final Kind[] kind;
    final short[] heights;
    final byte[] biomes;

    Raster(Window window, boolean wantHeights, boolean wantBiomes) {
      this.window = window;
      int n = window.cols() * window.rows();
      kind = new Kind[n];
      heights = wantHeights ? new short[n] : null;
      biomes = wantBiomes ? new byte[n] : null;
    }

    int minY(Terrain terrain) { return heights != null ? terrain.levelHeight.getMinY() : terrain.seaLevel - 1; }

    void record(Terrain terrain, NoiseBiomeResolver resolver, int index, int x, int z, NoiseColumn column) {
      kind[index] = terrain.kind(column);
      int top = column.findTopSolidBlockY();
      if (heights != null) heights[index] = (short) top;
      if (biomes != null) {
        int y = Math.max(top + 1, terrain.seaLevel);
        String name = resolver.getNoiseBiome(QuartPos.fromBlock(x), QuartPos.fromBlock(y), QuartPos.fromBlock(z)).getRegisteredName();
        biomes[index] = terrain.biomeIndex.get(name).byteValue();
      }
    }

    long count(Kind k) {
      long c = 0;
      for (Kind b : kind) if (b == k) c++;
      return c;
    }
  }

  static Raster sample(Terrain terrain, Window window, boolean wantHeights, boolean wantBiomes, int threads) throws Exception {
    Raster raster = new Raster(window, wantHeights, wantBiomes);
    int[] xs = IntStream.range(0, window.cols()).map(window::sampleX).toArray();
    int[] zs = IntStream.range(0, window.rows()).map(window::sampleZ).toArray();
    int minY = raster.minY(terrain);
    if (window.chunkMode()) {
      List<ChunkRun> xRuns = chunkRuns(xs), zRuns = chunkRuns(zs);
      parallel(zRuns.size(), threads, r -> {
        ChunkRun zRun = zRuns.get(r);
        NoiseBiomeResolver resolver = wantBiomes ? terrain.biomeResolver() : null;
        for (ChunkRun xRun : xRuns) {
          try (NoiseChunk chunk = terrain.noiseChunk(CHUNK, xRun.chunk() * CHUNK, minY, zRun.chunk() * CHUNK)) {
            for (int j = zRun.start(); j < zRun.end(); j++)
              for (int i = xRun.start(); i < xRun.end(); i++)
                raster.record(terrain, resolver, j * xs.length + i, xs[i], zs[j],
                    chunk.prepareColumn(xs[i] - xRun.chunk() * CHUNK, zs[j] - zRun.chunk() * CHUNK));
          }
        }
      });
    } else {
      // A strided volume samples just the requested columns. Keep the Y step
      // at one so overhangs and aquifers get the same checks as a single column.
      int side = window.stride() <= MAX_GROUP_STRIDE ? SAMPLE_GROUP : 1;
      int rowsPerTask = Math.clamp(zs.length / threads, 1, side);
      parallel(Math.ceilDiv(zs.length, rowsPerTask), threads, band -> {
        int z = band * rowsPerTask;
        int rows = Math.min(rowsPerTask, zs.length - z);
        NoiseBiomeResolver resolver = wantBiomes ? terrain.biomeResolver() : null;
        for (int x = 0; x < xs.length; x += side) {
          int cols = Math.min(side, xs.length - x);
          try (NoiseChunk group = terrain.noiseChunk(cols, rows, xs[x], minY, zs[z], side == 1 ? 1 : window.stride())) {
            for (int i = 0; i < cols; i++)
              for (int j = 0; j < rows; j++)
                raster.record(terrain, resolver, (z + j) * xs.length + x + i,
                    xs[x + i], zs[z + j], group.prepareColumn(i, j));
          }
        }
      });
    }
    return raster;
  }

  record ChunkRun(int chunk, int start, int end) {}

  static List<ChunkRun> chunkRuns(int[] coords) {
    List<ChunkRun> runs = new ArrayList<>();
    for (int start = 0; start < coords.length; ) {
      int chunk = Math.floorDiv(coords[start], CHUNK), end = start;
      while (end < coords.length && Math.floorDiv(coords[end], CHUNK) == chunk) end++;
      runs.add(new ChunkRun(chunk, start, end));
      start = end;
    }
    return runs;
  }

  static void parallel(int tasks, int threads, IntConsumer task) throws Exception {
    AtomicInteger done = new AtomicInteger();
    int tick = Math.max(1, tasks / 10);
    long start = System.nanoTime();
    ForkJoinPool pool = new ForkJoinPool(threads);
    try {
      pool.submit(() -> IntStream.range(0, tasks).parallel().forEach(t -> {
        task.accept(t);
        int d = done.incrementAndGet();
        if (tasks >= 50 && d % tick == 0)
          ERR.printf("  %3d%% after %.1fs%n", 100L * d / tasks, (System.nanoTime() - start) / 1e9);
      })).get();
    } finally {
      pool.shutdown();
    }
  }

  static void writeMask(Path path, Raster raster) throws IOException {
    byte[] pixels = new byte[raster.kind.length];
    for (int k = 0; k < pixels.length; k++) pixels[k] = raster.kind[k].pgm;
    try (OutputStream out = new BufferedOutputStream(Files.newOutputStream(path))) {
      out.write(("P5\n" + raster.window.cols() + " " + raster.window.rows() + "\n255\n").getBytes(StandardCharsets.US_ASCII));
      out.write(pixels);
    }
  }

  static void writeHeights(Path path, short[] heights) throws IOException {
    try (var out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(path)))) {
      for (short h : heights) out.writeShort(Short.reverseBytes(h));
    }
  }

  static Map<String, Object> summary(Terrain terrain, Raster raster, Outputs outputs, double seconds, int threads) {
    Window w = raster.window;
    Map<String, Object> s = new LinkedHashMap<>();
    s.put("minecraft_version", SharedConstants.getCurrentVersion().name());
    s.put("seed", Long.toString(w.seed()));
    s.put("preset", w.preset().id);
    s.put("center_x", w.centerX());
    s.put("center_z", w.centerZ());
    s.put("width_blocks", w.width());
    s.put("height_blocks", w.width() / 2);
    s.put("stride", w.stride());
    s.put("cols", w.cols());
    s.put("rows", w.rows());
    s.put("min_x", w.minX());
    s.put("min_z", w.minZ());
    s.put("first_sample_x", w.sampleX(0));
    s.put("first_sample_z", w.sampleZ(0));
    s.put("orientation", "row 0 is north (smallest z), column 0 is west (smallest x)");
    s.put("sample_rule", "x = minX + i*stride + stride/2, z likewise; when stride % 4 == 0 each moves to the nearest multiple of 4, ties to the smaller");
    s.put("mask_values", "0 = water at y = sea_level - 1 with no solid block above; 255 = top solid block at y >= sea_level - 1; "
        + "128 = neither (dry ground below sea level, or a non-water fluid at sea level)");
    s.put("sea_level", terrain.seaLevel);
    s.put("mode", w.chunkMode() ? "chunk" : "column");
    long n = raster.kind.length;
    s.put("pixels", n);
    s.put("solid_at_sea_level", raster.count(Kind.LAND));
    s.put("water_at_sea_level", raster.count(Kind.WATER));
    s.put("dry_below_sea_level", raster.count(Kind.DRY_BELOW_SEA));
    s.put("other_fluid_at_sea_level", raster.count(Kind.OTHER_FLUID));
    s.put("land_fraction", 1.0 - (double) raster.count(Kind.WATER) / n);
    s.put("solid_at_sea_level_fraction", (double) raster.count(Kind.LAND) / n);
    s.put("mask", outputs.mask().toString());
    if (outputs.heights() != null)
      s.put("heights", Map.of("path", outputs.heights().toString(), "dtype", "int16 little-endian, row-major",
          "value", "y of top solid block; min_y - 1 when the column has none"));
    if (outputs.biomes() != null) {
      s.put("biomes", Map.of("path", outputs.biomes().toString(), "dtype", "uint8 row-major index into biome_palette",
          "y", "quart containing max(top_solid + 1, sea_level)"));
      s.put("biome_palette", terrain.biomePalette);
    }
    s.put("threads", threads);
    s.put("seconds", Math.round(seconds * 1000) / 1000.0);
    s.put("thread_ms_per_pixel", Math.round(seconds * 1000 * threads / n * 10000) / 10000.0);
    return s;
  }

  static HolderLookup.Provider registries;
  // Consecutive windows can share the generator. Each other seed needs its
  // own registry-backed noise graph, so let the previous one be collected.
  record Recent(long seed, Preset preset, Terrain value) {}
  static Recent recent;

  static Terrain terrain(long seed, Preset preset) throws ReflectiveOperationException {
    if (recent == null || recent.seed() != seed || recent.preset() != preset) {
      recent = new Recent(seed, preset, new Terrain(registries, seed, preset));
    }
    return recent.value();
  }

  static Map<String, Object> runMask(List<String> args, int threads) throws Exception {
    if (args.size() < 7) throw new IllegalArgumentException("mask needs SEED CX CZ WIDTH STRIDE PRESET OUT");
    Window window = new Window(Long.parseLong(args.get(0)), Preset.parse(args.get(5)), Integer.parseInt(args.get(1)),
        Integer.parseInt(args.get(2)), Integer.parseInt(args.get(3)), Integer.parseInt(args.get(4)));
    Path mask = Path.of(args.get(6));
    Path heights = null, biomes = null;
    for (int k = 7; k < args.size(); k += 2) {
      switch (args.get(k)) {
        case "--heights" -> heights = Path.of(args.get(k + 1));
        case "--biomes" -> biomes = Path.of(args.get(k + 1));
        default -> throw new IllegalArgumentException("unknown option " + args.get(k));
      }
    }
    Path summaryPath = Path.of(mask.toString().replaceFirst("\\.pgm$", "") + ".json");
    Outputs outputs = new Outputs(mask, heights, biomes);
    Terrain terrain = terrain(window.seed(), window.preset());
    long start = System.nanoTime();
    Raster raster = sample(terrain, window, heights != null, biomes != null, threads);
    double seconds = (System.nanoTime() - start) / 1e9;
    writeMask(mask, raster);
    if (heights != null) writeHeights(heights, raster.heights);
    if (biomes != null) Files.write(biomes, raster.biomes);
    Map<String, Object> summary = summary(terrain, raster, outputs, seconds, threads);
    Files.writeString(summaryPath, new GsonBuilder().setPrettyPrinting().create().toJson(summary) + "\n");
    return summary;
  }

  static void runBatch(Path jobs, int threads) throws Exception {
    String[] fields = {"seed", "preset", "center_x", "center_z", "width_blocks", "stride", "cols", "rows", "land_fraction", "seconds", "mask"};
    OUT.println(String.join("\t", fields));
    for (String line : Files.readAllLines(jobs)) {
      String trimmed = line.strip();
      if (trimmed.isEmpty() || trimmed.startsWith("#")) continue;
      Map<String, Object> s = runMask(Arrays.asList(trimmed.split("\\s+")), threads);
      OUT.println(String.join("\t", Arrays.stream(fields).map(f -> String.valueOf(s.get(f))).toList()));
    }
  }

  static void runColumn(List<String> args) throws Exception {
    Terrain terrain = terrain(Long.parseLong(args.get(0)), Preset.parse(args.get(1)));
    int x = Integer.parseInt(args.get(2)), z = Integer.parseInt(args.get(3));
    NoiseColumn column = terrain.baseColumn(x, z);
    int top = column.findTopSolidBlockY();
    String biome = terrain.biomeResolver().getNoiseBiome(QuartPos.fromBlock(x),
        QuartPos.fromBlock(Math.max(top + 1, terrain.seaLevel)), QuartPos.fromBlock(z)).getRegisteredName();
    OUT.printf("x=%d z=%d top_solid_y=%d top_non_air_y=%d kind=%s surface_biome=%s%n",
        x, z, top, column.topBlockY(), terrain.kind(column).label, biome);
  }

  static int failures = 0;

  static void check(boolean ok, String what) {
    OUT.println((ok ? "PASS " : "FAIL ") + what);
    if (!ok) failures++;
  }

  static <T> void checkDatapack(ResourceKey<? extends Registry<T>> registry, Codec<T> codec, String dir) throws IOException {
    var ops = RegistryOps.create(JsonOps.INSTANCE, registries);
    int same = 0, total = 0;
    List<String> bad = new ArrayList<>();
    for (var holder : registries.lookupOrThrow(registry).listElements().toList()) {
      var id = holder.key().identifier();
      String resource = "data/" + id.getNamespace() + "/worldgen/" + dir + "/" + id.getPath() + ".json";
      var stream = TerrainMask.class.getClassLoader().getResourceAsStream(resource);
      total++;
      if (stream == null) { bad.add(id + " (no json)"); continue; }
      JsonElement shipped;
      try (var reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) { shipped = JsonParser.parseReader(reader); }
      JsonElement encoded = codec.encodeStart(ops, holder.value()).getOrThrow();
      var difference = firstDifference(encoded, shipped, "");
      if (difference.isEmpty()) same++; else bad.add(id + " at " + difference.get());
    }
    check(bad.isEmpty() && total > 0, String.format("%s: %d/%d bootstrap entries equal the jar's data pack json %s",
        dir, same, total, bad.isEmpty() ? "" : bad.subList(0, Math.min(3, bad.size()))));
  }

  static Optional<String> firstDifference(JsonElement encoded, JsonElement shipped, String path) {
    if (encoded.isJsonObject() && shipped.isJsonObject()) {
      var a = encoded.getAsJsonObject();
      var b = shipped.getAsJsonObject();
      if (!a.keySet().equals(b.keySet())) return Optional.of(path + " keys " + a.keySet() + " vs " + b.keySet());
      for (String key : a.keySet()) {
        var d = firstDifference(a.get(key), b.get(key), path + "." + key);
        if (d.isPresent()) return d;
      }
      return Optional.empty();
    }
    if (encoded.isJsonArray() && shipped.isJsonArray()) {
      var a = encoded.getAsJsonArray();
      var b = shipped.getAsJsonArray();
      if (a.size() != b.size()) return Optional.of(path + " length");
      for (int k = 0; k < a.size(); k++) {
        var d = firstDifference(a.get(k), b.get(k), path + "[" + k + "]");
        if (d.isPresent()) return d;
      }
      return Optional.empty();
    }
    if (encoded.isJsonPrimitive() && encoded.getAsJsonPrimitive().isNumber() && shipped.isJsonPrimitive()
        && shipped.getAsJsonPrimitive().isNumber()) {
      Number n = encoded.getAsNumber();
      boolean same = n instanceof Float f ? f == shipped.getAsFloat() : n.doubleValue() == shipped.getAsDouble();
      return same ? Optional.empty() : Optional.of(path + " " + n + " vs " + shipped);
    }
    return encoded.equals(shipped) ? Optional.empty() : Optional.of(path + " " + encoded + " vs " + shipped);
  }

  static int[] findCoast(Terrain terrain) {
    boolean previous = terrain.kind(terrain.baseColumn(-60000, -25000)) == Kind.LAND;
    for (int x = -60000 + 256; x < 60000; x += 256) {
      boolean land = terrain.kind(terrain.baseColumn(x, -25000)) == Kind.LAND;
      if (land != previous) return new int[] {x, -25000};
      previous = land;
    }
    throw new IllegalStateException("no coastline found");
  }

  static Raster checkAgainstBaseColumn(Terrain terrain, Window w, int threads) throws Exception {
    Raster raster = sample(terrain, w, true, false, threads);
    Raster seaLevelOnly = sample(terrain, w, false, false, threads);
    int mismatches = 0, heightMismatches = 0;
    for (int j = 0; j < w.rows(); j++)
      for (int i = 0; i < w.cols(); i++) {
        int x = w.centerX() - w.width() / 2 + i * w.stride() + w.stride() / 2;
        int z = w.centerZ() - w.width() / 4 + j * w.stride() + w.stride() / 2;
        if (w.stride() % 4 == 0) { x = Math.floorDiv(x + 1, 4) * 4; z = Math.floorDiv(z + 1, 4) * 4; }
        NoiseColumn reference = terrain.baseColumn(x, z);
        Kind expected = terrain.kind(reference);
        if (expected != raster.kind[j * w.cols() + i] || expected != seaLevelOnly.kind[j * w.cols() + i]) mismatches++;
        if (reference.findTopSolidBlockY() != raster.heights[j * w.cols() + i]) heightMismatches++;
      }
    long land = raster.count(Kind.LAND);
    check(mismatches == 0 && heightMismatches == 0 && land > 0 && land < raster.kind.length, String.format(
        "%s seed %d %s mode stride %d centre (%d,%d): %d px, solid-at-sea-level %d, kind mismatches %d, height mismatches %d vs getBaseColumn",
        w.preset().id, w.seed(), w.chunkMode() ? "chunk" : "column", w.stride(), w.centerX(), w.centerZ(),
        raster.kind.length, land, mismatches, heightMismatches));
    return raster;
  }

  static void checkSampleGroups(Terrain terrain, Window w, int threads) throws Exception {
    Raster actual = sample(terrain, w, true, true, threads);
    Raster mask = sample(terrain, w, false, false, 1);
    Raster expected = new Raster(w, true, true);
    NoiseBiomeResolver resolver = terrain.biomeResolver();
    for (int j = 0; j < w.rows(); j++)
      for (int i = 0; i < w.cols(); i++) {
        int x = w.sampleX(i), z = w.sampleZ(j);
        expected.record(terrain, resolver, j * w.cols() + i, x, z, terrain.baseColumn(x, z));
      }
    check(Arrays.equals(expected.kind, actual.kind) && Arrays.equals(expected.kind, mask.kind)
        && Arrays.equals(expected.heights, actual.heights) && Arrays.equals(expected.biomes, actual.biomes),
        String.format("%s seed %d: stride %d masks, heights and biomes agree with getBaseColumn",
            w.preset().id, w.seed(), w.stride()));
  }

  static void checkFiles(Window w, Raster expected, int threads) throws Exception {
    Path dir = Files.createTempDirectory("terrainmask");
    Path mask = dir.resolve("m.pgm"), heights = dir.resolve("h.i16");
    runMask(List.of(Long.toString(w.seed()), Integer.toString(w.centerX()), Integer.toString(w.centerZ()), Integer.toString(w.width()),
        Integer.toString(w.stride()), w.preset().id, mask.toString(), "--heights", heights.toString()), threads);
    byte[] pgm = Files.readAllBytes(mask), raw = Files.readAllBytes(heights);
    byte[] header = ("P5\n" + w.cols() + " " + w.rows() + "\n255\n").getBytes(StandardCharsets.US_ASCII);
    boolean ok = Arrays.equals(Arrays.copyOf(pgm, header.length), header) && pgm.length == header.length + expected.kind.length
        && raw.length == 2 * expected.heights.length;
    for (int k = 0; ok && k < expected.kind.length; k++)
      ok = pgm[header.length + k] == expected.kind[k].pgm
          && (short) ((raw[2 * k] & 0xff) | (raw[2 * k + 1] << 8)) == expected.heights[k];
    check(ok, String.format("%s seed %d: mask command files (pgm + i16) hold the checked raster", w.preset().id, w.seed()));
    for (Path p : List.of(mask, heights, dir.resolve("m.json"), dir)) Files.deleteIfExists(p);
  }

  static void checkFullChunks(Terrain terrain, int[] coast, Preset preset, long seed) {
    long blocks = 0, diffs = 0;
    int[][] chunks = {{0, 0}, {-1, -1}, {coast[0] >> 4, coast[1] >> 4}, {-1875000, 1874999}};
    for (int[] c : chunks)
      try (NoiseChunk chunk = terrain.noiseChunk(CHUNK, c[0] * CHUNK, terrain.levelHeight.getMinY(), c[1] * CHUNK)) {
        for (int z = 0; z < CHUNK; z++)
          for (int x = 0; x < CHUNK; x++) {
            NoiseColumn a = chunk.prepareColumn(x, z);
            BlockState[] states = new BlockState[terrain.levelHeight.getHeight()];
            for (int k = 0; k < states.length; k++) states[k] = a.getBlock(terrain.levelHeight.getMinY() + k);
            NoiseColumn b = terrain.baseColumn(c[0] * CHUNK + x, c[1] * CHUNK + z);
            for (int k = 0; k < states.length; k++, blocks++)
              if (states[k] != b.getBlock(terrain.levelHeight.getMinY() + k)) diffs++;
          }
      }
    check(diffs == 0, String.format("%s seed %d: 16x16 NoiseChunk equals getBaseColumn on %d blocks (%d diffs), incl. chunk (-1875000,1874999)",
        preset.id, seed, blocks, diffs));
  }

  static void checkBatchTerrain(int threads) throws Exception {
    long a = 12345L, b = -4530634556500121041L;
    Window first = new Window(a, Preset.DEFAULT, -140, 76, 128, 8);
    Window same = new Window(a, Preset.DEFAULT, 0, 76, 128, 8);
    Window seed = new Window(b, Preset.DEFAULT, -140, 76, 128, 8);
    Window preset = new Window(b, Preset.LARGE_BIOMES, -140, 76, 128, 8);
    for (Window w : List.of(first, same, seed, preset, seed, first)) {
      Raster actual = sample(terrain(w.seed(), w.preset()), w, true, true, threads);
      Terrain fresh = new Terrain(registries, w.seed(), w.preset());
      Raster expected = sample(fresh, w, true, true, threads);
      check(Arrays.equals(actual.kind, expected.kind)
          && Arrays.equals(actual.heights, expected.heights)
          && Arrays.equals(actual.biomes, expected.biomes),
          "batch columns match a fresh generator at " + w);
    }
  }

  static void runSelftest(List<String> args, int threads) throws Exception {
    int outside = 0, layouts = 0;
    for (int stride = 1; stride <= 24; stride++)
      for (int centre = -9; centre <= 9; centre++) {
        Window w = new Window(0, Preset.DEFAULT, centre, centre, 8 * stride, stride);
        layouts++;
        for (int i = 0; i < w.cols(); i++)
          if (w.sampleX(i) < w.minX() + i * stride || w.sampleX(i) >= w.minX() + (i + 1) * stride) outside++;
        for (int j = 0; j < w.rows(); j++)
          if (w.sampleZ(j) < w.minZ() + j * stride || w.sampleZ(j) >= w.minZ() + (j + 1) * stride) outside++;
      }
    check(outside == 0, String.format("every sample lies inside its pixel (%d layouts, strides 1..24, %d outside)", layouts, outside));
    long[] seeds = args.isEmpty() ? new long[] {12345L, -4530634556500121041L} : args.stream().mapToLong(Long::parseLong).toArray();
    checkDatapack(Registries.NOISE_SETTINGS, NoiseGeneratorSettings.DIRECT_CODEC, "noise_settings");
    checkDatapack(Registries.DENSITY_FUNCTION, DensityFunction.CODEC, "density_function");
    checkDatapack(Registries.NOISE, NormalNoise.DIRECT_CODEC, "noise");
    checkBatchTerrain(threads);

    for (Preset preset : Preset.values()) {
      for (long seed : seeds) {
        Terrain terrain = terrain(seed, preset);
        int[] coast = findCoast(terrain);

        checkFullChunks(terrain, coast, preset, seed);

        Window dense = new Window(seed, preset, coast[0], coast[1], 128, 1);
        Window sparse = new Window(seed, preset, coast[0], coast[1], 128, 4);
        Raster denseRaster = checkAgainstBaseColumn(terrain, dense, threads);
        Raster sparseRaster = checkAgainstBaseColumn(terrain, sparse, threads);
        checkAgainstBaseColumn(terrain, new Window(seed, preset, coast[0] - 1, coast[1] + 1, 96, 3), threads);
        checkAgainstBaseColumn(terrain, new Window(seed, preset, coast[0] + 1, coast[1] + 2, 128, 4), threads);
        checkAgainstBaseColumn(terrain, new Window(seed, preset, coast[0], coast[1], 4096, 64), threads);

        // The last group is partial on both axes in a 26 × 13 raster.
        for (int stride : new int[] {3, 4, 8, 12, 16, MAX_GROUP_STRIDE, 32})
          checkSampleGroups(terrain, new Window(seed, preset, coast[0] + 1, coast[1] - 1, 26 * stride, stride), threads);
        checkFiles(dense, denseRaster, threads);

        int crossDiffs = 0;
        for (int j = 0; j < sparse.rows(); j++)
          for (int i = 0; i < sparse.cols(); i++) {
            int di = sparse.sampleX(i) - dense.minX(), dj = sparse.sampleZ(j) - dense.minZ();
            if (denseRaster.kind[dj * dense.cols() + di] != sparseRaster.kind[j * sparse.cols() + i]) crossDiffs++;
          }
        check(crossDiffs == 0, String.format("%s seed %d: stride-4 column mode agrees with stride-1 chunk mode on all %d shared pixels",
            preset.id, seed, sparse.cols() * sparse.rows()));

        Window big = new Window(seed, preset, -coast[0], -coast[1], 8192, 64);
        Raster one = sample(terrain, big, false, true, 1), many = sample(terrain, big, false, true, threads);
        check(Arrays.equals(one.kind, many.kind) && Arrays.equals(one.biomes, many.biomes),
            String.format("%s seed %d: 1 thread and %d threads give identical mask and biomes", preset.id, seed, threads));
      }
    }
    OUT.println(failures == 0 ? "selftest passed" : failures + " selftest checks failed");
    if (failures != 0) System.exit(1);
  }

  static void runNoise(List<String> args) throws ReflectiveOperationException {
    if (args.size() < 3 || args.size() % 2 == 0) throw new IllegalArgumentException("noise SEED X Z [X Z...]");
    var random = terrain(Long.parseLong(args.getFirst()), Preset.DEFAULT).random;
    var land = random.getOrCreateNoise(Noises.CONTINENTALNESS);
    var temperature = random.getOrCreateNoise(Noises.TEMPERATURE);
    for (int j = 1; j < args.size(); j += 2) {
      double x = Double.parseDouble(args.get(j)) / 4.0, z = Double.parseDouble(args.get(j + 1)) / 4.0;
      OUT.println(land.get(x, 0, z) + " " + temperature.get(x, 0, z));
    }
  }

  static final String USAGE = """
      usage:
        mask SEED CX CZ WIDTH STRIDE PRESET OUT.pgm [--heights OUT.i16] [--biomes OUT.u8]
        batch JOBS.tsv            one mask argument list per line, # comments allowed
        column SEED PRESET X Z    Mojang getBaseColumn at one block column
        noise SEED X Z [X Z...]   unshifted continentalness and temperature
        selftest [SEED...]        compare against getBaseColumn and the jar's data pack
      global option: --threads N (default: all cores). PRESET is default or large_biomes.""";

  public static void main(String[] argv) throws Exception {
    List<String> args = new ArrayList<>(Arrays.asList(argv));
    int threads = Runtime.getRuntime().availableProcessors();
    int t = args.indexOf("--threads");
    if (t >= 0) {
      threads = Integer.parseInt(args.get(t + 1));
      args.subList(t, t + 2).clear();
    }
    if (args.isEmpty()) {
      ERR.println(USAGE);
      System.exit(2);
    }
    String command = args.remove(0);
    SharedConstants.tryDetectVersion();
    Bootstrap.bootStrap();
    registries = VanillaRegistries.createWorldLookup();
    switch (command) {
      case "mask" -> {
        Map<String, Object> s = runMask(args, threads);
        OUT.printf("%s: %dx%d px, land_fraction %.4f, %.1fs%n", s.get("mask"), s.get("cols"), s.get("rows"), s.get("land_fraction"), s.get("seconds"));
      }
      case "batch" -> runBatch(Path.of(args.get(0)), threads);
      case "column" -> runColumn(args);
      case "noise" -> runNoise(args);
      case "selftest" -> runSelftest(args, threads);
      default -> {
        ERR.println(USAGE);
        System.exit(2);
      }
    }
    System.exit(0);
  }
}
