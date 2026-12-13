package dev.rscode.mobile;

import java.io.*;
import java.nio.file.*;

/** Only private project worktrees may be accessed by path, never external storage. */
final class ProjectFiles {
  static File checked(File base, File requested) throws IOException {
    Path root = base.getCanonicalFile().toPath();
    Path actual = requested.getCanonicalFile().toPath();
    if (!actual.startsWith(root)
        || actual.getNameCount() < root.getNameCount() + 2
        || !requested.getAbsoluteFile().toPath().normalize().equals(actual))
      throw new IOException("Not a regular project path");
    for (Path part : root.relativize(actual))
      if (part.toString().equalsIgnoreCase(".git"))
        throw new IOException("Git metadata is protected");
    if (!Files.isRegularFile(actual, LinkOption.NOFOLLOW_LINKS))
      throw new IOException("Not a project file");
    return actual.toFile();
  }

  static void replace(File base, File requested, byte[] content) throws IOException {
    File destination = checked(base, requested);
    Path dest = destination.toPath();
    Path tmp = Files.createTempFile(dest.getParent(), ".rscode-", ".tmp");
    try {
      try (FileOutputStream f = new FileOutputStream(tmp.toFile())) {
        f.write(content);
        f.getFD().sync();
      }
      Files.setPosixFilePermissions(tmp, Files.getPosixFilePermissions(dest));
      Files.move(tmp, dest, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    } finally {
      Files.deleteIfExists(tmp);
    }
  }
}
