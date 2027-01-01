import com.mojang.datafixers.util.Pair;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipFile;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.FeatureSorter;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterLists;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.material.MapColor;

/** Writes the tables that film-draw needs, read from the player's own server jar. Usage: DrawTables SERVER_JAR OUT_DIR */
public final class DrawTables {
  static Object get(Object from, String name) throws Exception {
    for (Class<?> c = from.getClass(); c != null; c = c.getSuperclass())
      for (Field field : c.getDeclaredFields())
        if (field.getName().equals(name)) { field.setAccessible(true); return field.get(from); }
    throw new IllegalStateException(from.getClass() + " has no field " + name);
  }

  /** Nodes in search order: seven ranges, then the child count and the biome or first child. */
  static void tree(Object root, List<String> biomes, DataOutputStream out) throws Exception {
    var queue = new ArrayList<Object>(List.of(root));
    for (int i = 0; i < queue.size(); i++) {
      var node = queue.get(i);
      for (var range : (Climate.Parameter[]) get(node, "parameterSpace")) {
        out.writeInt((int) range.min());
        out.writeInt((int) range.max());
      }
      if (node.getClass().getSimpleName().equals("Leaf")) {
        out.writeInt(0);
        out.writeInt(biomes.indexOf(name((Holder<?>) get(node, "value"))));
      } else {
        var children = (Object[]) get(node, "children");
        out.writeInt(children.length);
        out.writeInt(queue.size());
        queue.addAll(List.of(children));
      }
    }
  }

  static String name(Holder<?> holder) { return holder.unwrapKey().orElseThrow().identifier().getPath(); }

  public static void main(String[] args) throws Exception {
    SharedConstants.tryDetectVersion();
    Bootstrap.bootStrap();
    var out = Files.createDirectories(Path.of(args[1]));
    var json = new StringBuilder("{");
    try (var zip = new ZipFile(args[0])) {
      var entries = new TreeMap<String, String>();
      for (var entry : java.util.Collections.list(zip.entries())) {
        var path = entry.getName();
        if (!path.endsWith(".json") || !(path.startsWith("data/minecraft/worldgen/") || path.startsWith("data/minecraft/tags/block/")
            || path.startsWith("data/minecraft/tags/worldgen/") || path.startsWith("data/minecraft/tags/fluid/"))) continue;
        var key = path.substring("data/minecraft/".length(), path.length() - 5);
        entries.put(key, new String(zip.getInputStream(entry).readAllBytes(), "UTF-8"));
      }
      entries.forEach((key, text) -> json.append(json.length() > 1 ? ",\n\"" : "\"").append(key).append("\":").append(text));
    }
    Files.writeString(out.resolve("worldgen.json"), json.append("}"));

    var palette = new ByteArrayOutputStream();
    var ints = new DataOutputStream(palette);
    for (int i = 0; i < 256; i++) ints.writeInt(MapColor.getColorFromPackedId(i));
    Files.write(out.resolve("palette.bin"), palette.toByteArray());

    // Three bytes per state: map color, then sixteen flags.
    var states = new ByteArrayOutputStream();
    var names = new StringBuilder();
    int next = 0;
    for (var state : Block.BLOCK_STATE_REGISTRY) {
      if (Block.getId(state) != next++) throw new IllegalStateException("State ids have gaps");
      var fluid = state.getFluidState();
      int flags = (state.isAir() ? 1 : 0) | (fluid.getType() == Fluids.WATER ? 2 : 0)
          | (fluid.getType() == Fluids.LAVA ? 4 : 0) | (fluid.isSource() ? 8 : 0)
          | (state.isFaceSturdy(EmptyBlockGetter.INSTANCE, BlockPos.ZERO, Direction.UP) ? 16 : 0)
          | (state.hasOffsetFunction() ? 32 : 0) | (state.canBeReplaced() ? 64 : 0) | (state.canOcclude() ? 128 : 0)
          | (state.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO) ? 256 : 0)
          | (state.isSolidRender() ? 512 : 0) | (state.isSolid() ? 1024 : 0)
          | (state.getLightEmission() > 0 ? 2048 : 0)
          | (state.isFaceSturdy(EmptyBlockGetter.INSTANCE, BlockPos.ZERO, Direction.DOWN) ? 4096 : 0)
          | (state.isFaceSturdy(EmptyBlockGetter.INSTANCE, BlockPos.ZERO, Direction.UP, net.minecraft.world.level.block.SupportType.CENTER) ? 8192 : 0);
      states.write(state.getMapColor(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).id);
      states.write(flags);
      states.write(flags >> 8);
    }
    Files.write(out.resolve("states.bin"), states.toByteArray());
    for (var block : BuiltInRegistries.BLOCK) {
      var all = block.getStateDefinition().getPossibleStates();
      int first = Block.getId(all.getFirst());
      names.append(BuiltInRegistries.BLOCK.getKey(block).getPath()).append('\t').append(first).append('\t')
          .append(all.size()).append('\t').append(Block.getId(block.defaultBlockState()));
      int stride = all.size();
      for (var property : block.getStateDefinition().getProperties()) {
        var values = property.getPossibleValues();
        stride /= values.size();
        names.append('\t').append(property.getName()).append('=').append(stride);
        int at = 0;
        for (var value : values) {
          names.append(',').append(valueName(property, value));
          for (var state : all)
            if (state.getValue(property).equals(value) && (Block.getId(state) - first) / stride % values.size() != at)
              throw new IllegalStateException("Unexpected state order for " + block);
          at++;
        }
      }
      names.append('\n');
    }
    Files.writeString(out.resolve("blocks.tsv"), names);

    var registries = VanillaRegistries.createWorldLookup();
    var preset = registries.lookupOrThrow(Registries.MULTI_NOISE_BIOME_SOURCE_PARAMETER_LIST)
        .getOrThrow(MultiNoiseBiomeSourceParameterLists.OVERWORLD);
    var source = MultiNoiseBiomeSource.createFromPreset(preset);
    var possible = List.copyOf(source.possibleBiomes());
    var biomes = possible.stream().map(DrawTables::name).toList();
    Files.writeString(out.resolve("biomes.txt"), String.join("\n", biomes) + "\n");
    var nodes = new ByteArrayOutputStream();
    tree(get(get(preset.value().parameters(), "index"), "root"), biomes, new DataOutputStream(nodes));
    Files.write(out.resolve("climate.bin"), nodes.toByteArray());

    var text = new StringBuilder();
    var steps = FeatureSorter.buildFeaturesPerStep(possible, biome -> biome.value().getGenerationSettings().features(), true);
    for (int step = 0; step < steps.size(); step++)
      for (var feature : steps.get(step).features()) {
        String id = registries.lookupOrThrow(Registries.PLACED_FEATURE).listElements()
            .filter(holder -> holder.value() == feature).map(DrawTables::name).findFirst().orElseThrow();
        text.append(step).append('\t').append(id).append('\n');
      }
    Files.writeString(out.resolve("features.tsv"), text);
  }

  @SuppressWarnings({"unchecked", "rawtypes"})
  static String valueName(net.minecraft.world.level.block.state.properties.Property property, Comparable value) {
    return property.getName(value);
  }
}
