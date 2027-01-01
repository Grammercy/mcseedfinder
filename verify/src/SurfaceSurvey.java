import com.mojang.authlib.GameProfile;
import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Function;
import java.util.function.Supplier;
import net.minecraft.CrashReport;
import net.minecraft.SharedConstants;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.WorldLoader;
import net.minecraft.server.WorldStem;
import net.minecraft.server.level.ChunkResult;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.GenerationChunkHolder;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.server.packs.resources.CloseableResourceManager;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.util.StaticCache2D;
import net.minecraft.util.Util;
import net.minecraft.util.context.ContextMap;
import net.minecraft.util.thread.BlockableEventLoop;
import net.minecraft.world.entity.decoration.GlowItemFrame;
import net.minecraft.world.item.MapItem;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeGenerationSettings;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.CarvingMask;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.Strategy;
import net.minecraft.world.level.chunk.status.ChunkPyramid;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.chunk.status.ChunkStatusTasks;
import net.minecraft.world.level.chunk.status.ChunkStep;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.Beardifier;
import net.minecraft.world.level.levelgen.ChunkTerrainBuilder;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.WorldDimensions;
import net.minecraft.world.level.levelgen.WorldGenSettings;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.level.levelgen.structure.placement.ConcentricRingsStructurePlacement;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.level.storage.LevelDataAndDimensions;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.level.storage.PrimaryLevelData;

public final class SurfaceSurvey {
  private static final PrintStream OUT = System.out;
  private static final PrintStream ERRORS = System.err;
  /** collect relies on how this release schedules its chunk steps. */
  private static final String VERSION = "26.4.1";
  /** Use the original loop, which requests one chunk at a time on the server thread. */
  private static final boolean BLOCKING = Boolean.getBoolean("survey.blocking");
  /** Film captures leave out what a map cannot show. This generates complete worlds for comparison. */
  private static final boolean EXACT = Boolean.getBoolean("survey.exact");
  private static final int STALL_SECONDS = 30;

  static void fail(Throwable failure) {
    try {
      failure.printStackTrace(ERRORS);
      ERRORS.flush();
    } finally {
      Runtime.getRuntime().halt(1);
    }
  }

  /**
   * Stop when chunk generation crashes or the calling process dies. The game stores a crash for the server loop to
   * throw, but the test server never does, so its chunk would stay unfinished forever.
   */
  static void guard() throws Exception {
    var field = BlockableEventLoop.class.getDeclaredField("delayedCrash");
    field.setAccessible(true);
    String pid = System.getenv("SURVEY_PARENT");
    var parent = pid == null ? null : ProcessHandle.of(Long.parseLong(pid)).orElse(null);
    Thread.ofPlatform().daemon().name("guard").start(() -> {
      try {
        while (true) {
          if (field.get(null) instanceof Supplier<?> crash)
            throw new IllegalStateException("chunk generation failed", ((CrashReport) crash.get()).getException());
          if (pid != null && (parent == null || !parent.isAlive()))
            throw new IllegalStateException("the calling process has ended");
          Thread.sleep(100);
        }
      } catch (Throwable failure) {
        fail(failure);
      }
    });
  }

  /**
   * Generate only what a filled map can show. A map draws the top block of each column and darkens water by its depth,
   * down to ten blocks. Terrain below FLOOR is plain stone, the empty sky is not sampled, and decoration that stays
   * underground or under water is left out. Skipped features keep their index, so every other feature draws the same
   * random numbers as in an ordinary world.
   */
  static final class VisibleTerrain extends NoiseBasedChunkGenerator {
    private static final int FLOOR = Integer.getInteger("survey.floor", 32), SKY = 128, TOP = 320, MARGIN = 24;
    private static final Set<String> HIDDEN = Set.of("amethyst_geode", "monster_room", "monster_room_deep",
        "fossil_upper", "fossil_lower", "ore_tuff", "ore_iron_middle", "ore_gold", "ore_gold_lower", "ore_redstone",
        "ore_redstone_lower", "ore_diamond", "ore_diamond_medium", "ore_diamond_large", "ore_diamond_buried", "ore_lapis",
        "ore_lapis_buried", "ore_infested", "underwater_magma", "glow_lichen", "sculk_vein", "sculk_patch_deep_dark",
        "dripstone_cluster", "large_dripstone", "pointed_dripstone", "lush_caves_ceiling_vegetation", "cave_vines",
        "lush_caves_clay", "lush_caves_vegetation", "spore_blossom", "classic_vines_cave_feature", "seagrass_cold",
        "seagrass_deep", "seagrass_deep_cold", "seagrass_deep_warm", "seagrass_normal", "seagrass_river", "seagrass_simple",
        "seagrass_swamp", "seagrass_warm", "kelp_cold", "kelp_warm");
    private final Aquifer.FluidPicker fluids;
    private final Method carve;

    VisibleTerrain(NoiseBasedChunkGenerator vanilla) throws Exception {
      super(vanilla.getBiomeSource(), vanilla.generatorSettings());
      var picker = NoiseBasedChunkGenerator.class.getDeclaredMethod("createFluidPicker", NoiseGeneratorSettings.class);
      picker.setAccessible(true);
      fluids = (Aquifer.FluidPicker) picker.invoke(null, generatorSettings().value());
      carve = Arrays.stream(NoiseBasedChunkGenerator.class.getDeclaredMethods())
          .filter(m -> m.getName().equals("generateCarvingMask")).findFirst().orElseThrow();
      carve.setAccessible(true);
      validate(); // number the features before some are hidden
      var getter = ChunkGenerator.class.getDeclaredField("generationSettingsGetter");
      getter.setAccessible(true);
      var visible = new ConcurrentHashMap<Holder<Biome>, BiomeGenerationSettings>();
      Function<Holder<Biome>, BiomeGenerationSettings> trim = biome -> visible.computeIfAbsent(biome, VisibleTerrain::trim);
      getter.set(this, trim);
    }

    private static BiomeGenerationSettings trim(Holder<Biome> biome) {
      var all = biome.value().getGenerationSettings();
      var kept = new BiomeGenerationSettings.PlainBuilder();
      for (var carver : all.getCarvers()) kept.addCarver(carver);
      for (int step = 0; step < all.features().size(); step++)
        for (var feature : all.features().get(step))
          if (!HIDDEN.contains(feature.unwrapKey().map(key -> key.identifier().getPath()).orElse("")))
            kept.addFeature(step, feature);
      return kept.build();
    }

    /** Surface biomes do not change with height above the ground, so look them up once for the sky and the deep rock. */
    @Override
    public CompletableFuture<ChunkAccess> createNoiseBiomes(
        RandomState random, Blender blender, ProtoChunk chunk, PalettedContainerFactory containers) {
      return CompletableFuture.supplyAsync(() -> {
        var pool = random.acquireDensityBufferPool();
        var context = SamplerContext.builder().enableCaches().useBufferArena(pool).build();
        try {
          int low = QuartPos.fromBlock(FLOOR), high = QuartPos.fromBlock(SKY) - 1;
          int west = QuartPos.fromBlock(chunk.getPos().getMinBlockX()), north = QuartPos.fromBlock(chunk.getPos().getMinBlockZ());
          var source = biomeSource.createResolverForChunk(
              random.createClimateSampler(context), west, low, north, 4, high - low + 1, 4);
          @SuppressWarnings("unchecked")
          var ends = (Holder<Biome>[]) new Holder<?>[32];
          chunk.fillNoiseBiomesFromNoise(containers, (x, y, z) -> {
            if (y > low && y < high) return source.getNoiseBiome(x, y, z);
            int at = (x - west) * 4 + z - north + (y <= low ? 0 : 16);
            if (ends[at] == null) ends[at] = source.getNoiseBiome(x, y <= low ? low : high, z);
            return ends[at];
          });
        } finally {
          context.clearCaches();
          random.releaseDensityBufferPool(pool);
        }
        return chunk;
      }, Util.backgroundExecutor().forName("createNoiseBiomes"));
    }

    @Override
    public CompletableFuture<ChunkAccess> buildTerrain(ChunkAccess chunk, Blender blender, RandomState random,
        StructureManager structures, WorldGenRegion region, Set<Holder<Biome>> biomes) {
      return CompletableFuture.supplyAsync(() -> {
        // Badlands pillars are added after the height is known.
        boolean low = biomes.stream().noneMatch(biome -> biome.is(Biomes.ERODED_BADLANDS));
        if (!low || !fill(chunk, blender, random, structures, region, biomes, SKY))
          fill(chunk, blender, random, structures, region, biomes, TOP);
        return chunk;
      }, Util.backgroundExecutor().forName("buildTerrain"));
    }

    /** Returns false, with the chunk untouched, when the land comes close to the top of the sampled range. */
    private boolean fill(ChunkAccess chunk, Blender blender, RandomState random, StructureManager structures,
        WorldGenRegion region, Set<Holder<Biome>> biomes, int top) {
      var settings = generatorSettings().value();
      var pos = chunk.getPos();
      var volume = new DensityVolume(16, top - FLOOR, 16, pos.getMinBlockX(), FLOOR, pos.getMinBlockZ());
      var fields = ContextMap.builder()
          .set(Beardifier.CONTEXT_KEY, Beardifier.forStructuresInChunk(structures, pos)).build();
      try (var noise = new NoiseChunk(random, volume, fields, settings.noiseRouter().finalDensity(),
               settings.aquifers().orElseThrow(), fluids)) {
        if (top < TOP && noise.volumeWithBlocks().sizeY() > top - FLOOR - MARGIN) return false;
        var climate = settings.noiseRouter().createClimateSampler(noise.cachingSamplers());
        var mask = (CarvingMask) carve.invoke(this, chunk, blender, random, region, biomeSource.createResolver(climate),
            chunk.getHeightAccessorForGeneration(), random.verticalAnchors());
        new ChunkTerrainBuilder(random, noise.cachingSamplers(), noise.volumeWithBlocks(), settings.materialRule().value(),
            chunk, biomes).fillChunk(chunk, noise, mask);
      } catch (ReflectiveOperationException failure) {
        throw new IllegalStateException(failure);
      }
      var sections = chunk.getSections();
      for (int i = 0; i < chunk.getSectionIndex(FLOOR); i++)
        sections[i] = new LevelChunkSection(new PalettedContainer<>(Blocks.STONE.defaultBlockState(), BLOCKS), sections[i].getBiomes());
      return true;
    }

    private static final Strategy<BlockState> BLOCKS = Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY);

    /** Maps do not show light or animals. */
    static void skipLight() throws Exception {
      var steps = ChunkPyramid.GENERATION_PYRAMID.steps();
      for (Class<?> type = steps.getClass(); type != null; type = type.getSuperclass())
        for (var field : type.getDeclaredFields())
          if (field.getType() == Object[].class && !Modifier.isStatic(field.getModifiers())) {
            field.setAccessible(true);
            var array = (Object[]) field.get(steps);
            for (var status : new ChunkStatus[]{ChunkStatus.LIGHT, ChunkStatus.SPAWN}) {
              var old = steps.get(status.getIndex());
              array[status.getIndex()] = new ChunkStep(old.targetStatus(), old.directDependencies(),
                  old.accumulatedDependencies(), old.blockStateWriteRadius(), ChunkStatusTasks::passThrough);
            }
            return;
          }
      throw new IllegalStateException("could not skip lighting");
    }
  }

  static WorldStem stem(LevelStorageSource.LevelStorageAccess access, PackRepository packs, long seed,
      boolean reopen, boolean display, boolean fast) throws Exception {
    packs.reload();
    var existing = reopen ? access.getUnfixedDataTagWithFallback() : null;
    var configuration = reopen ? LevelStorageSource.readDataConfig(existing) : WorldDataConfiguration.DEFAULT;
    var config = new WorldLoader.InitConfig(new WorldLoader.PackConfig(packs, configuration, false, true),
        Commands.CommandSelection.INTEGRATED, LevelBasedPermissionSet.OWNER);
    CompletableFuture<WorldStem> ready = Util.blockUntilDone(executor -> WorldLoader.load(config, ctx -> {
      var registry = ctx.datapackDimensions().lookupOrThrow(Registries.LEVEL_STEM);
      if (reopen) {
        var saved = LevelStorageSource.getLevelDataAndDimensions(
            access, existing, ctx.dataConfiguration(), registry, ctx.datapackWorldRegistries());
        return new WorldLoader.DataLoadOutput<>(
            saved.worldDataAndGenSettings(), saved.dimensions().dimensionsRegistryAccess());
      }
      var normal = WorldPresets.createNormalWorldDimensions(ctx.datapackWorldRegistries());
      var dimensions = fast ? visibleOverworld(normal) : normal;
      var complete = dimensions.bake(registry);
      var settings = new LevelSettings((display ? "Map wall | " : "Earth | ") + seed, GameType.CREATIVE,
          LevelSettings.DifficultySettings.DEFAULT, true, ctx.dataConfiguration());
      var data = new PrimaryLevelData(settings, complete.specialWorldProperty(), complete.lifecycle());
      var world = new WorldGenSettings(new WorldOptions(seed, true, false), dimensions);
      return new WorldLoader.DataLoadOutput<>(
          new LevelDataAndDimensions.WorldDataAndGenSettings(data, world), complete.dimensionsRegistryAccess());
    }, WorldStem::new, Util.backgroundExecutor(), executor));
    return ready.get();
  }

  /** An Overworld on its own, limited to what a map can show. */
  static WorldDimensions visibleOverworld(WorldDimensions normal) {
    var overworld = normal.dimensions().get(LevelStem.OVERWORLD);
    try {
      return new WorldDimensions(Map.of(LevelStem.OVERWORLD,
          new LevelStem(overworld.type(), new VisibleTerrain((NoiseBasedChunkGenerator) overworld.generator()))));
    } catch (Exception failure) {
      throw new IllegalStateException(failure);
    }
  }

  /** Loading the data pack takes longer than some walls. It does not depend on the seed, so load it once. */
  private static WorldStem shared;

  static WorldStem anotherSeed(WorldStem loaded, long seed) {
    var keepOpen = (CloseableResourceManager) Proxy.newProxyInstance(SurfaceSurvey.class.getClassLoader(),
        new Class<?>[]{CloseableResourceManager.class}, (self, method, args) -> {
          if (method.getName().equals("close")) return null;
          try {
            return method.invoke(loaded.resourceManager(), args);
          } catch (InvocationTargetException failure) {
            throw failure.getCause();
          }
        });
    var old = (PrimaryLevelData) loaded.worldDataAndGenSettings().data();
    var settings = new LevelSettings("Earth | " + seed, GameType.CREATIVE, LevelSettings.DifficultySettings.DEFAULT, true,
        old.getDataConfiguration());
    var data = new PrimaryLevelData(settings, PrimaryLevelData.SpecialWorldProperty.NONE, old.worldGenSettingsLifecycle());
    var world = new WorldGenSettings(new WorldOptions(seed, true, false), loaded.worldDataAndGenSettings().genSettings().dimensions());
    return new WorldStem(keepOpen, loaded.dataPackResources(), loaded.registries(),
        new LevelDataAndDimensions.WorldDataAndGenSettings(data, world));
  }

  /**
   * Strongholds lie within about 25,000 blocks of the origin. Finding all 128 is slow and is repeated for every seed, so
   * worlds that are only viewed far away go without them. The game skips the search when the count is zero.
   */
  static void skipStrongholds(WorldStem world) throws Exception {
    var count = ConcentricRingsStructurePlacement.class.getDeclaredField("count");
    count.setAccessible(true);
    for (var set : world.registries().compositeAccess().lookupOrThrow(Registries.STRUCTURE_SET).listElements().toList())
      if (set.value().placement() instanceof ConcentricRingsStructurePlacement rings) {
        if (rings.distance() > 32 || rings.count() > 128) throw new IllegalStateException("unexpected stronghold rings");
        count.setInt(rings, 0);
        if (rings.count() != 0) throw new IllegalStateException("could not skip strongholds");
      }
  }

  static GameTestServer testWorld(LevelStorageSource.LevelStorageAccess access, long seed, boolean reopen,
      boolean display, boolean surface, boolean remote, boolean fast) throws Exception {
    var packs = ServerPacksSource.createPackRepository(access);
    WorldStem world;
    if (fast) {
      if (shared == null) shared = stem(access, packs, seed, false, false, true);
      world = anotherSeed(shared, seed);
    } else {
      world = stem(access, packs, seed, reopen, display, false);
    }
    if (remote) skipStrongholds(world);
    if (surface)
      world.worldDataAndGenSettings().data().overworldData().setInitialized(true);
    // GameTestServer.create does not accept a custom WorldStem.
    var create =
        GameTestServer.class.getDeclaredConstructor(Thread.class, LevelStorageSource.LevelStorageAccess.class,
            PackRepository.class, WorldStem.class, Optional.class, boolean.class, int.class);
    create.setAccessible(true);
    var test = create.newInstance(Thread.currentThread(), access, packs, world, Optional.empty(), false, 1);
    var init = GameTestServer.class.getDeclaredMethod("initServer");
    init.setAccessible(true);
    if (!(Boolean) init.invoke(test))
      throw new IllegalStateException("game test init failed");
    return test;
  }

  static void landing(GameTestServer world, int x, int z, boolean reopen) {
    var level = world.overworld();
    var chunk = level.getChunk(x >> 4, z >> 4);
    int y = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x & 15, z & 15);
    var ground = new BlockPos(x, y, z);
    var block = chunk.getBlockState(ground);
    if (block.isAir() || !block.getFluidState().isEmpty())
      throw new IllegalArgumentException("choose a dry landing spot. Found " + block + " at " + ground);
    var pos = ground.above();
    for (BlockPos space : new BlockPos[]{pos, pos.above()}) {
      var body = chunk.getBlockState(space);
      if (!body.getCollisionShape(level, space).isEmpty() || !body.getFluidState().isEmpty())
        throw new IllegalStateException("Blocked landing at " + space + " by " + body);
    }
    if (!reopen)
      world.setRespawnData(LevelData.RespawnData.of(Level.OVERWORLD, pos, 180, 0));
    var spawn = level.getRespawnData();
    if (!spawn.dimension().equals(Level.OVERWORLD) || !spawn.pos().equals(pos)) {
      throw new IllegalStateException("Unexpected spawn " + spawn + " expected " + pos);
    }
    OUT.printf(
        "Seed %d at %d %d %d, surface %s, %s%n", level.getSeed(), x, y + 1, z, block, chunk.getPersistedStatus());
  }

  /** Request a row of chunks. On the server thread getChunkFuture would block for each one in turn. */
  static CompletableFuture<ChunkResult<ChunkAccess>>[] request(
      ServerChunkCache src, int west, int east, int z, ChunkStatus status) {
    @SuppressWarnings("unchecked")
    var chunks = (CompletableFuture<ChunkResult<ChunkAccess>>[]) new CompletableFuture<?>[east - west + 1];
    Runnable all = () -> {
      for (int k = 0; k < chunks.length; k++) {
        chunks[k] = src.getChunkFuture(west + k, z, status, true);
        chunks[k].whenComplete((result, failure) -> {
          if (failure != null || !result.isSuccess())
            fail(new IllegalStateException("missing chunk: " + (result == null ? null : result.getError()), failure));
        });
      }
    };
    if (BLOCKING)
      all.run();
    else
      CompletableFuture.runAsync(all).join();
    return chunks;
  }

  static ChunkAccess await(ServerChunkCache src, CompletableFuture<ChunkResult<ChunkAccess>> request) {
    var workers = (ForkJoinPool) Util.backgroundExecutor().service();
    long busy = System.nanoTime();
    while (!request.isDone()) {
      boolean ran = src.pollTask();
      if (ran || !workers.isQuiescent())
        busy = System.nanoTime();
      else if (System.nanoTime() - busy > TimeUnit.SECONDS.toNanos(STALL_SECONDS))
        throw new IllegalStateException("chunk generation stopped before its chunk was ready");
      if (!ran)
        LockSupport.parkNanos(50_000);
    }
    var chunk = request.join().orElse(null);
    if (chunk == null)
      throw new IllegalStateException("missing chunk");
    return chunk;
  }

  /** Add structures, trees and other features to one chunk. Its neighbors must have their terrain. */
  static void decorate(ServerChunkCache src, int x, int z) {
    var map = src.chunkMap;
    var step = ChunkPyramid.GENERATION_PYRAMID.getStepTo(ChunkStatus.FEATURES);
    StaticCache2D<GenerationChunkHolder> area = StaticCache2D.create(
        x, z, step.directDependencies().getRadius(), (i, j) -> map.acquireGeneration(ChunkPos.pack(i, j)));
    try {
      var made = map.applyStep(area.get(x, z), step, area);
      if (!made.isDone())
        throw new IllegalStateException("decoration did not finish on this thread");
      made.join();
    } finally {
      area.forEach(map::releaseGeneration);
    }
  }

  static void collect(GameTestServer test, int cx, int cz, int width, Path out) throws Exception {
    int x0 = cx - width / 2, z0 = cz - width / 4, x1 = x0 + width, z1 = z0 + width / 2;
    var level = test.overworld();
    int n = width * width / 2;
    var state = new short[n];
    var height = new short[n];
    var floor = new short[n];
    var water = new byte[n];
    var color = new int[n];
    var blocks = new LinkedHashMap<String, Short>();
    var src = level.getChunkSource();
    var pos = new BlockPos.MutableBlockPos();
    long begin = System.nanoTime();
    int count = 0;
    int west = x0 >> 4, north = z0 >> 4, east = (x1 - 1) >> 4, south = (z1 - 1) >> 4;
    // Terrain does not depend on order, so it is generated in parallel, a few rows ahead. Decoration does, so it runs
    // on this thread, one chunk at a time. It needs the terrain around a chunk and changes blocks one chunk away.
    var terrain = new ArrayList<CompletableFuture<ChunkResult<ChunkAccess>>[]>();
    var decorated = new HashSet<Long>();
    var full = new ArrayList<CompletableFuture<ChunkResult<ChunkAccess>>[]>();
    for (int j = north; j <= south + 1; j++) {
      if (j <= south) {
        while (!BLOCKING && terrain.size() < Math.min(j + 4, south) - north + 5)
          terrain.add(request(src, west - 2, east + 2, north - 2 + terrain.size(), ChunkStatus.TERRAIN));
        for (int i = west; !BLOCKING && i <= east; i++) {
          for (int a = i - 1; a <= i + 1; a++) {
            for (int b = j - 1; b <= j + 1; b++) {
              if (!decorated.add(ChunkPos.pack(a, b)))
                continue;
              for (int v = b - 1; v <= b + 1; v++)
                for (int u = a - 1; u <= a + 1; u++) await(src, terrain.get(v - north + 2)[u - west + 2]);
              decorate(src, a, b);
            }
          }
        }
        full.add(request(src, west, east, j, ChunkStatus.FULL));
      }
      if (j == north)
        continue;
      // Read the previous row, so that its lighting and this decoration overlap.
      for (int i = west; i <= east; i++) {
        var chunk = await(src, full.get(j - north - 1)[i - west]);
        if (chunk.getPersistedStatus() != ChunkStatus.FULL)
          throw new IllegalStateException("missing full chunk");
        count++;
        for (int z = Math.max(z0, j * 16 - 16); z < Math.min(z1, j * 16); z++) {
          for (int x = Math.max(x0, i * 16); x < Math.min(x1, i * 16 + 16); x++) {
            int p = (z - z0) * width + x - x0;
            int y = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x & 15, z & 15);
            int oy = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR, x & 15, z & 15);
            height[p] = (short) y;
            floor[p] = (short) oy;
            var b = chunk.getBlockState(pos.set(x, y, z));
            if (b.isAir() && y >= level.getMinY())
              throw new IllegalStateException("air at top " + pos);
            if (!chunk.getBlockState(pos.set(x, y + 1, z)).isAir())
              throw new IllegalStateException("wrong height " + pos);
            String name = BuiltInRegistries.BLOCK.getKey(b.getBlock()).toString();
            state[p] = blocks.computeIfAbsent(name, k -> (short) blocks.size());
            water[p] = (byte) (b.getFluidState().is(Fluids.WATER) ? 1 : 0);
            color[p] = b.getMapColor(chunk, pos.set(x, y, z)).col;
          }
        }
      }
      OUT.printf(Locale.ROOT, "Row %d/%d, %d full, %d loaded, %.2f s%n", j - north,
          south - north + 1, count, src.getLoadedChunksCount(), (System.nanoTime() - begin) * 1e-9);
    }
    Files.createDirectories(out);
    try (var data =
             new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(out.resolve("terrain.bin"))))) {
      for (int i = 0; i < n; i++) {
        data.writeShort(height[i]);
        data.writeShort(floor[i]);
        data.writeShort(state[i]);
        data.writeByte(water[i]);
        data.writeInt(color[i]);
      }
    }
    Files.write(out.resolve("materials.txt"), blocks.keySet());
    Files.writeString(out.resolve("world.txt"),
        String.format(Locale.ROOT, "%d %d %d %d %d%n", level.getSeed(), cx, cz, width, count));
    if (OUT.checkError())
      throw new IOException("could not write the log");
  }

  // A level-zero map at its center sees all four corners. Sixteen updates
  // visit every column even when the previous column did not change.
  static void filledMaps(GameTestServer test, int cx, int cz, int width, Path out) throws Exception {
    var level = test.overworld();
    var profile = new GameProfile(UUIDUtil.createOfflinePlayerUUID("Cartographer"), "Cartographer");
    var player = new ServerPlayer(test, level, profile, ClientInformation.createDefault());
    int west = cx - width / 2, north = cz - width / 4;
    int firstX = Math.floorDiv(west + 64, 128), firstZ = Math.floorDiv(north + 64, 128);
    int lastX = Math.floorDiv(west + width + 63, 128), lastZ = Math.floorDiv(north + width / 2 + 63, 128);
    Files.createDirectories(out);
    try (var table = new DataOutputStream(Files.newOutputStream(out.resolve("palette.bin")))) {
      for (int i = 0; i < 256; i++) table.writeInt(MapColor.getColorFromPackedId(i));
    }
    var index = new StringBuilder();
    long start = System.nanoTime();
    int count = 0;
    // Request every row up front so that the workers stay busy. The first row is the northern shading sample.
    var src = level.getChunkSource();
    int top = firstZ * 8 - 5;
    var rows = new ArrayList<CompletableFuture<ChunkResult<ChunkAccess>>[]>();
    for (int z = top; z < lastZ * 8 + 4; z++)
      rows.add(request(src, firstX * 8 - 4, lastX * 8 + 3, z, ChunkStatus.FULL));
    for (int j = firstZ; j <= lastZ; j++) {
      for (int z = j * 8 - 5; z < j * 8 + 4; z++)
        for (var chunk : rows.get(z - top)) await(src, chunk);
      for (int i = firstX; i <= lastX; i++) {
        int x = i * 128, z = j * 128;
        var item = MapItem.create(level, x, z, (byte) 0, false, false);
        var data = MapItem.getSavedData(item, level);
        if (data == null || data.centerX != x || data.centerZ != z || data.scale != 0)
          throw new IllegalStateException("Unexpected filled map grid");
        player.setPos(x + 0.5, 192, z + 0.5);
        var map = (MapItem) item.getItem();
        // A map fills one column in sixteen per update, and carries on while it sees changes. Starting at its first column
        // fills it all at once.
        data.getHoldingPlayer(player).step = 15;
        map.update(level, player, data);
        for (byte value : data.colors)
          if ((value & 255) < 4) throw new IllegalStateException("Unexplored map at " + x + ", " + z);
        int id = item.get(DataComponents.MAP_ID).id();
        Files.write(out.resolve("map-" + id + ".bin"), data.colors);
        index.append(id).append(' ').append(x).append(' ').append(z).append('\n');
        OUT.printf(Locale.ROOT, "%d maps, center %d %d, %.2f s%n",
            ++count, x, z, (System.nanoTime() - start) * 1e-9);
      }
    }
    Files.writeString(out.resolve("maps.txt"), index);
  }

  // Reopen the exact explored map bytes in a separate Creative display copy.
  // The backing and platform are above the landscape and never enter the maps.
  static void gallery(GameTestServer test, int cx, int cz, int width, Path source, Path output)
      throws Exception {
    var level = test.overworld();
    int west = cx - width / 2, north = cz - width / 4;
    int firstX = Math.floorDiv(west + 64, 128), firstZ = Math.floorDiv(north + 64, 128);
    int cols = Math.floorDiv(west + width + 63, 128) - firstX + 1;
    int rows = Math.floorDiv(north + width / 2 + 63, 128) - firstZ + 1;
    int bx = (cx & ~15) + 2, bz = (cz & ~15) + 2, by = 238;
    int displayZ = bz + 1 + (cols + 1) / 2;
    var seen = new boolean[rows * cols];
    for (int y = -1; y <= rows; y++) {
      for (int x = -1; x <= cols; x++) {
        level.setBlockAndUpdate(new BlockPos(bx + x, by + y, bz), Blocks.POLISHED_DEEPSLATE.defaultBlockState());
      }
    }
    int standing = by + rows / 2 - 1;
    for (int z = displayZ - 2; z <= displayZ + 2; z++) {
      for (int x = bx + cols / 2 - 3; x <= bx + cols / 2 + 3; x++) {
        level.setBlockAndUpdate(new BlockPos(x, standing - 1, z), Blocks.DARK_OAK_PLANKS.defaultBlockState());
      }
    }
    for (var line : Files.readAllLines(source.resolve("maps.txt"))) {
      String[] fields = line.split(" ");
      int id = Integer.parseInt(fields[0]), x = Integer.parseInt(fields[1]), z = Integer.parseInt(fields[2]);
      int col = x / 128 - firstX, row = z / 128 - firstZ;
      if (x % 128 != 0 || z % 128 != 0 || col < 0 || row < 0 || col >= cols || row >= rows
          || seen[col + cols * row]) throw new IllegalStateException("Invalid map location");
      seen[col + cols * row] = true;
      var item = MapItem.create(level, x, z, (byte) 0, false, false);
      var data = MapItem.getSavedData(item, level);
      byte[] raw = Files.readAllBytes(source.resolve("map-" + id + ".bin"));
      if (raw.length != 128 * 128) throw new IllegalStateException("Incomplete map");
      System.arraycopy(raw, 0, data.colors, 0, raw.length);
      level.setMapData(item.get(DataComponents.MAP_ID), data.locked());
      var pos = new BlockPos(bx + col, by + rows - 1 - row, bz + 1);
      var frame = new GlowItemFrame(level, pos, Direction.SOUTH);
      frame.setItem(item, false);
      if (!level.addFreshEntity(frame)) throw new IllegalStateException("Could not place frame " + pos);
    }
    for (boolean present : seen) if (!present) throw new IllegalStateException("Missing map in gallery");
    var spawn = new BlockPos(bx + cols / 2, standing, displayZ);
    level.getGameRules().set(GameRules.RESPAWN_RADIUS, 0, test);
    test.setRespawnData(LevelData.RespawnData.of(Level.OVERWORLD, spawn, 180, 0));
    test.saveEverything(true, true, true);
    Files.writeString(output.resolve("gallery.txt"),
        String.format(Locale.ROOT, "%d %d %d %d %d%n", cols, rows, spawn.getX(), spawn.getY(), spawn.getZ()));
    OUT.printf(Locale.ROOT, "%d maps in glow item frames at %s%n", seen.length, spawn);
  }

  static void captureWall(GameTestServer test, Path root, String shot, int x, int z) throws Exception {
    var level = test.overworld();
    var chunks = level.getChunkSource();
    if (Math.floorMod(x, 128) != 64 || Math.floorMod(z, 128) != 0 ||
        Math.abs((long) x) + 256 > 29999984 || Math.abs((long) z) + 192 > 29999984)
      throw new IllegalArgumentException("Misaligned map wall at " + x + " " + z);
    var dest = Files.createDirectory(root.resolve(shot));
    filledMaps(test, x, z, 512, dest);
    var positions = Files.readAllLines(dest.resolve("maps.txt"));
    if (positions.size() != 12) throw new IllegalStateException("Incomplete wall");
    for (int i = 0; i < 12; i++) {
      String[] row = positions.get(i).split(" ");
      if (Integer.parseInt(row[1]) != x - 192 + (i % 4) * 128 ||
          Integer.parseInt(row[2]) != z - 128 + (i / 4) * 128)
        throw new IllegalStateException("Wrong map center in " + dest);
    }
    Files.writeString(dest.resolve("center.txt"), level.getSeed() + " " + x + " " + z + "\n");
    // This disposable world only exports map colors. Mark the generated
    // chunks clean so the ticket expiry can unload them without writing
    // region files. Turning off saving would also disable unloading.
    for (int cz = (z >> 4) - 32; cz <= (z >> 4) + 32; cz++) {
      for (int cx = (x >> 4) - 32; cx <= (x >> 4) + 32; cx++) {
        var holder = chunks.chunkMap.getUpdatingChunkIfPresent(ChunkPos.pack(cx, cz));
        if (holder == null) continue;
        var chunk = holder.getLatestChunk();
        if (chunk != null) chunk.tryMarkSaved();
      }
    }
    for (int step = 0; step < 4; step++) chunks.tick(() -> true, false);
  }

  // A single-seed batch reuses its Overworld. Every view still has to cover exactly twelve adjacent maps.
  static void film(GameTestServer test, Path list, Path root) throws Exception {
    long begin = System.nanoTime();
    int count = 0;
    for (String line : Files.readAllLines(list)) {
      if (line.isBlank()) continue;
      String[] fields = line.strip().split("\\s+");
      if (fields.length != 3 || !fields[0].matches("[0-9]+"))
        throw new IllegalArgumentException("Expected a shot number and a wall center");
      captureWall(test, root, fields[0], Integer.parseInt(fields[1]), Integer.parseInt(fields[2]));
      OUT.printf(Locale.ROOT, "Wall %s finished, %d views, %d loaded chunks, %.2f s%n",
          fields[0], ++count, test.overworld().getChunkSource().getLoadedChunksCount(), (System.nanoTime() - begin) * 1e-9);
    }
  }

  record Shot(String id, long seed, int x, int z) {}

  static void distinctFilm(Path list, Path root) throws Exception {
    var jobs = new ArrayList<Shot>();
    var used = new HashSet<Long>();
    var names = new HashSet<String>();
    for (String line : Files.readAllLines(list)) {
      if (line.isBlank()) continue;
      String[] parts = line.strip().split("\\s+");
      if (parts.length != 4 || !parts[0].matches("[0-9]+"))
        throw new IllegalArgumentException("Expected frame, seed, X and Z");
      var job = new Shot(parts[0], Long.parseLong(parts[1]), Integer.parseInt(parts[2]), Integer.parseInt(parts[3]));
      if (!names.add(job.id()) || !used.add(job.seed()))
        throw new IllegalArgumentException("Duplicate frame or seed at " + line);
      if (Files.exists(root.resolve(job.id())))
        throw new IllegalArgumentException("Output already exists for frame " + job.id());
      jobs.add(job);
    }
    if (jobs.isEmpty()) throw new IllegalArgumentException("Empty capture list");
    Files.createDirectories(root);
    int count = 0;
    for (Shot job : jobs) {
      long begin = System.nanoTime();
      // Use a fresh save and a fresh server per seed. Only the Java runtime and its compiled code survive the cut.
      Path scratch = Files.createTempDirectory(root, ".terrain-");
      try {
        var loader = LevelStorageSource.createDefault(scratch);
        try (var access = loader.validateAndCreateAccess("world");
             var test = testWorld(access, job.seed(), false, false, true,
                 Math.max(Math.abs((long) job.x()), Math.abs((long) job.z())) > 100_000, !EXACT)) {
          if (test.overworld().getSeed() != job.seed() || test.isPublished())
            throw new IllegalStateException("Unexpected test world for frame " + job.id());
          captureWall(test, scratch, job.id(), job.x(), job.z());
        }
        Files.move(scratch.resolve(job.id()), root.resolve(job.id()), java.nio.file.StandardCopyOption.ATOMIC_MOVE);
      } finally {
        try (var paths = Files.walk(scratch)) {
          for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(path);
        }
      }
      OUT.printf(Locale.ROOT, "Frame %s seed %d done, %d/%d, %.2f s%n",
          job.id(), job.seed(), ++count, jobs.size(), (System.nanoTime() - begin) * 1e-9);
    }
  }

  public static void main(String[] args) throws Exception {
    boolean distinct = args.length > 0 && args[0].equals("film-seeds");
    boolean film = args.length > 0 && args[0].equals("film-maps");
    boolean tilesOnly = args.length == 7 && args[5].equals("--skip-chunk-save")
        && (args[0].equals("filled-maps") || args[0].equals("surface-maps"));
    if (distinct ? args.length != 3 : film ? args.length != 4 : args.length < 5 || !(args[0].equals("gallery") ? args.length == 7
        : (args[0].equals("surface") || args[0].equals("filled-maps") || args[0].equals("surface-maps")) ? args.length == 6 || tilesOnly
        : (args[0].equals("save") || args[0].equals("reopen")) && args.length == 5))
      throw new IllegalArgumentException(
          "film-seeds LIST OUT | film-maps SEED LIST OUT | surface SEED X Z WIDTH OUT | filled-maps|surface-maps SEED X Z WIDTH [--skip-chunk-save] OUT | gallery SEED X Z WIDTH TILES OUT | save|reopen SEED X Z DIRECTORY");
    Thread.currentThread().setUncaughtExceptionHandler((thread, failure) -> failure.printStackTrace(ERRORS));
    SharedConstants.tryDetectVersion();
    Bootstrap.bootStrap();
    if (distinct) {
      if (!VERSION.equals(SharedConstants.getCurrentVersion().id()))
        throw new IllegalStateException("Map captures require " + VERSION);
      guard();
      try {
        if (!EXACT) VisibleTerrain.skipLight();
        distinctFilm(Path.of(args[1]), Path.of(args[2]));
        Runtime.getRuntime().halt(0);
      } catch (Throwable failure) {
        fail(failure);
      }
      return;
    }
    String action = args[0];
    long seed = Long.parseLong(args[1]);
    int x = film ? 0 : Integer.parseInt(args[2]), z = film ? 0 : Integer.parseInt(args[3]);
    boolean reopen = action.equals("reopen");
    boolean combined = action.equals("surface-maps");
    boolean surface = action.equals("surface") || combined;
    boolean maps = action.equals("filled-maps") || combined || film;
    if (surface || maps) {
      String version = SharedConstants.getCurrentVersion().id();
      if (!version.equals(VERSION))
        throw new IllegalStateException("the survey requires " + VERSION + ", found " + version);
      guard();
    }
    boolean display = action.equals("gallery");
    Path root = Path.of(args[args.length - 1]).toAbsolutePath();
    String folder = "Earth-" + seed;
    if (!reopen && Files.exists(root.resolve(folder))) {
      throw new IllegalArgumentException("choose a fresh working directory");
    }
    if (reopen && !Files.isRegularFile(root.resolve(folder).resolve("level.dat"))) {
      throw new IllegalArgumentException("no level.dat in test copy");
    }
    int width = (surface || (maps && !film) || display) ? Integer.parseInt(args[4]) : 16;
    if (width <= 0 || width % 4 != 0 || width > 4096 || Math.abs((long) x) + width / 2 > 29999984
        || Math.abs((long) z) + width / 4 > 29999984)
      throw new IllegalArgumentException("invalid frame");
    Files.createDirectories(root);
    var loader = LevelStorageSource.createDefault(root);
    try (var access = loader.validateAndCreateAccess(folder)) {
      if (reopen) {
        var summary = access.fixAndGetSummary();
        if (!summary.isCompatible() || summary.requiresManualConversion())
          throw new IllegalStateException("incompatible save");
        OUT.println("Loading " + summary.getLevelName());
      }
      try (var world = testWorld(access, seed, reopen, display, surface || film, false, film && !EXACT)) {
        if (world.overworld().getSeed() != seed || world.isPublished())
          throw new IllegalStateException("unexpected test world");
        if (surface || maps) {
          try {
            if (film) {
              if (!EXACT) VisibleTerrain.skipLight();
              film(world, Path.of(args[2]), root);
              Runtime.getRuntime().halt(0);
            }
            if (surface) collect(world, x, z, width, root);
            if (maps) filledMaps(world, x, z, width, root);
            // Map items live in server storage. Flush them before skipping
            // the regional chunk saves for a disposable survey.
            if (tilesOnly) world.getDataStorage().saveAndJoin();
          } catch (Throwable failure) {
            // The normal shutdown waits forever if chunk generation failed.
            fail(failure);
          }
          if (!maps || tilesOnly) Runtime.getRuntime().halt(0);
        } else if (display) {
          gallery(world, x, z, width, Path.of(args[5]), root);
        } else {
          landing(world, x, z, reopen);
        }
      }
    } finally {
      Util.shutdownExecutors();
    }
  }
}
