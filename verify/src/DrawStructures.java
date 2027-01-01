import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipFile;
import net.minecraft.SharedConstants;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.FrontAndTop;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.RandomizableContainer;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.JigsawBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;

/**
 * Writes the structure templates that film-draw needs, read from the player's own server jar.
 * Usage: DrawStructures SERVER_JAR OUT_DIR
 * templates.txt has one line per template: name, size, palette count, first block, block count, then one
 * field per jigsaw block: x,y,z,front,top,joint,placement,selection,final_state,name,target,pool.
 * template_blocks.bin holds two big-endian ints per block, palette after palette: x | y << 10 | z << 20 | 1 << 30 for
 * a loot container, then the state. All palettes of a template have the same block count.
 * beard_kernel.bin holds the game's terrain shaping kernel as big-endian floats.
 * state_turns.bin holds four big-endian ints per block state: turned a quarter clockwise, mirrored left-right,
 * mirrored front-back, and 1 for a loot container.
 */
public final class DrawStructures {
  static Object get(Object from, String name) throws Exception {
    for (Class<?> c = from.getClass(); c != null; c = c.getSuperclass())
      for (Field field : c.getDeclaredFields())
        if (field.getName().equals(name)) { field.setAccessible(true); return field.get(from); }
    throw new IllegalStateException(from.getClass() + " has no field " + name);
  }

  static int stateOf(String text) throws Exception {
    BlockState state = BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK, text, true).blockState();
    return state.is(Blocks.STRUCTURE_VOID) ? -1 : Block.getId(state);
  }

  // Placing one of these draws a loot seed from the chunk's random.
  static boolean isLoot(BlockState state) {
    if (!(state.getBlock() instanceof EntityBlock e)) return false;
    try { return e.newBlockEntity(BlockPos.ZERO, state) instanceof RandomizableContainer; } catch (Throwable t) { return false; }
  }

  public static void main(String[] args) throws Exception {
    SharedConstants.tryDetectVersion();
    Bootstrap.bootStrap();
    var out = Files.createDirectories(Path.of(args[1]));
    var text = new StringBuilder();
    var bytes = new ByteArrayOutputStream();
    var ints = new DataOutputStream(bytes);
    int total = 0;
    var fixer = DataFixers.getDataFixer();
    try (var zip = new ZipFile(args[0])) {
      var names = new java.util.TreeSet<String>();
      for (var entry : java.util.Collections.list(zip.entries()))
        if (entry.getName().startsWith("data/minecraft/structure/") && entry.getName().endsWith(".nbt")) names.add(entry.getName());
      for (var path : names) {
        CompoundTag tag;
        try (var in = zip.getInputStream(zip.getEntry(path))) { tag = NbtIo.readCompressed(in, NbtAccounter.unlimitedHeap()); }
        tag = DataFixTypes.STRUCTURE.updateToCurrentVersion(fixer, tag, NbtUtils.getDataVersion(tag, 500));
        var template = StructureTemplate.load(BuiltInRegistries.BLOCK, tag);
        var palettes = (List<?>) get(template, "palettes");
        var size = template.getSize();
        if (size.getX() > 1023 || size.getY() > 1023 || size.getZ() > 1023) throw new IllegalStateException("Template too large: " + path);
        String name = path.substring("data/minecraft/structure/".length(), path.length() - 4);
        int count = -1;
        for (var palette : palettes) {
          int n = 0;
          for (var info : ((StructureTemplate.Palette) palette).blocks()) {
            if (info.state().is(Blocks.STRUCTURE_BLOCK)) continue;
            int state = Block.getId(info.state());
            if (info.state().is(Blocks.JIGSAW) && info.nbt() != null) state = stateOf(info.nbt().getStringOr("final_state", "minecraft:air"));
            if (state < 0) continue;
            boolean loot = info.nbt() != null && isLoot(info.state());
            ints.writeInt(info.pos().getX() | info.pos().getY() << 10 | info.pos().getZ() << 20 | (loot ? 1 << 30 : 0));
            ints.writeInt(state);
            n++;
          }
          if (count >= 0 && n != count) throw new IllegalStateException("Palettes differ in size: " + path);
          count = n;
        }
        if (count < 0) count = 0;
        text.append(name).append('\t').append(size.getX()).append('\t').append(size.getY()).append('\t').append(size.getZ())
            .append('\t').append(palettes.size()).append('\t').append(total).append('\t').append(count);
        total += count * palettes.size();
        if (!palettes.isEmpty()) {
          var raw = ((StructureTemplate.Palette) palettes.getFirst()).blocks(Blocks.JIGSAW);
          for (var jigsaw : template.getJigsaws(BlockPos.ZERO, Rotation.NONE)) {
            FrontAndTop facing = jigsaw.state().getValue(JigsawBlock.ORIENTATION);
            int finalState = 0;
            for (var info : raw)
              if (info.pos().equals(jigsaw.pos()) && info.nbt() != null) finalState = stateOf(info.nbt().getStringOr("final_state", "minecraft:air"));
            text.append('\t').append(jigsaw.pos().getX()).append(',').append(jigsaw.pos().getY()).append(',').append(jigsaw.pos().getZ())
                .append(',').append(facing.front().get3DDataValue()).append(',').append(facing.top().get3DDataValue())
                .append(',').append(jigsaw.jointType().getSerializedName())
                .append(',').append(jigsaw.placementPriority()).append(',').append(jigsaw.selectionPriority()).append(',').append(finalState)
                .append(',').append(jigsaw.name() == null ? "" : jigsaw.name().toString())
                .append(',').append(jigsaw.target().toString()).append(',').append(jigsaw.pool().identifier().toString());
          }
        }
        text.append('\n');
      }
    }
    Files.writeString(out.resolve("templates.txt"), text);
    var kernelField = net.minecraft.world.level.levelgen.Beardifier.class.getDeclaredField("BEARD_KERNEL");
    kernelField.setAccessible(true);
    var kernelBytes = new ByteArrayOutputStream();
    var kernelInts = new DataOutputStream(kernelBytes);
    for (float f : (float[]) kernelField.get(null)) kernelInts.writeFloat(f);
    Files.write(out.resolve("beard_kernel.bin"), kernelBytes.toByteArray());
    Files.write(out.resolve("template_blocks.bin"), bytes.toByteArray());
    var turnBytes = new ByteArrayOutputStream();
    var turnInts = new DataOutputStream(turnBytes);
    int next = 0;
    for (var state : Block.BLOCK_STATE_REGISTRY) {
      if (Block.getId(state) != next++) throw new IllegalStateException("State ids have gaps");
      turnInts.writeInt(Block.getId(state.rotate(Rotation.CLOCKWISE_90)));
      turnInts.writeInt(Block.getId(state.mirror(Mirror.LEFT_RIGHT)));
      turnInts.writeInt(Block.getId(state.mirror(Mirror.FRONT_BACK)));
      turnInts.writeInt(isLoot(state) ? 1 : 0);
    }
    Files.write(out.resolve("state_turns.bin"), turnBytes.toByteArray());
  }
}
