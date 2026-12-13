package dev.rscode.mobile;

import java.io.*;
import java.nio.file.*;

public final class ProjectFilesTest {
  static void denied(File base, Path p) throws Exception {
    try {
      ProjectFiles.checked(base, p.toFile());
      throw new AssertionError(p);
    } catch (IOException good) {
    }
  }

  public static void main(String[] args) throws Exception {
    Path root = Files.createTempDirectory("project-check");
    Path dir = Files.createDirectories(root.resolve("projects/demo"));
    File base = dir.getParent().toFile();
    Path f = Files.writeString(dir.resolve("demo.rs"), "a");
    ProjectFiles.replace(base, f.toFile(), new byte[] {98});
    if (!Files.readString(f).equals("b")) throw new AssertionError();
    Path out = Files.writeString(root.resolve("outside"), "data");
    denied(base, out);
    denied(base, Files.createSymbolicLink(dir.resolve("link"), out));
    denied(
        base,
        Files.writeString(Files.createDirectories(dir.resolve(".git")).resolve("config"), "data"));
    try (java.util.stream.Stream<Path> stream = Files.walk(root)) {
      for (Path p : stream.sorted(java.util.Comparator.reverseOrder()).toArray(Path[]::new))
        Files.delete(p);
    }
    System.out.println("Projects: atomic replacement and path isolation passed");
  }
}
