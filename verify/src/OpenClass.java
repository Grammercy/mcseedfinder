import java.lang.classfile.AccessFlags;
import java.lang.classfile.ClassFile;
import java.lang.reflect.AccessFlag;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarFile;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Copies a jar with one class no longer final, so that an adapter can extend it. The copy drops the signature, which
 * would reject the changed class and keeps Java from caching the others.
 */
final class OpenClass {
  public static void main(String[] args) throws Exception {
    String target = args[1].replace('.', '/') + ".class";
    boolean found = false;
    try (var jar = new JarFile(args[0]); var out = new ZipOutputStream(Files.newOutputStream(Path.of(args[2])))) {
      for (var entry : jar.stream().toList()) {
        String name = entry.getName();
        if (entry.isDirectory() || name.matches("META-INF/[^/]*\\.(MF|SF|RSA|DSA|EC)")) continue;
        byte[] data = jar.getInputStream(entry).readAllBytes();
        if (name.equals(target)) {
          found = true;
          var file = ClassFile.of();
          data = file.transformClass(file.parse(data), (builder, element) -> {
            if (element instanceof AccessFlags flags) builder.withFlags(flags.flagsMask() & ~AccessFlag.FINAL.mask());
            else builder.with(element);
          });
        }
        out.putNextEntry(new ZipEntry(name));
        out.write(data);
      }
    }
    if (!found) throw new IllegalArgumentException("no " + target + " in " + args[0]);
  }
}
