package dev.rscode.mobile;

import dev.rscode.mobile.GitPanel.Local;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.stream.Stream;

public class GitTest {
  interface Operation {
    void run() throws Exception;
  }

  static void rejects(Operation op) throws Exception {
    try {
      op.run();
      throw new AssertionError("Expected rejection");
    } catch (IOException expected) {
      // Only local validation errors count, not transport failures.
    }
  }

  static void contains(String text, String part) {
    if (!text.contains(part)) throw new AssertionError("Missing " + part + ": " + text);
  }

  public static void main(String[] args) throws Exception {
    Path home = Files.createTempDirectory("git-panel-test");
    try {
      File root = home.resolve("projects").toFile();
      Local.prepare(root);
      rejects(() -> Local.init(root, "../invalid", null));
      rejects(() -> Local.init(root, "invalid", "file:///tmp/not-a-repo"));
      rejects(() -> Local.init(root, "invalid", "https://user@example.org/repo.git"));
      File repo = Local.init(root, "mobile", null);
      rejects(() -> Local.init(root, "mobile", null));
      contains(Local.log(repo), "No commits");
      contains(Local.status(repo), "clean");
      rejects(() -> Local.createFile(repo, ".git/config"));
      rejects(() -> Local.createFile(repo, "a/../outside"));
      rejects(() -> Local.createFile(repo, "/absolute"));
      Files.createSymbolicLink(repo.toPath().resolve("link"), home);
      rejects(() -> Local.createFile(repo, "link/outside"));
      rejects(() -> Local.file(repo, new File(repo, "link")));
      Files.delete(repo.toPath().resolve("link"));
      File file = Local.createFile(repo, "src/café.txt");
      rejects(() -> Local.createFile(repo, "src/café.txt"));
      Files.writeString(file.toPath(), "first\n");
      if (!Local.file(repo, file).equals(file)) throw new AssertionError();
      contains(Local.entries(repo, repo, false).toString(), "src/");
      if (Local.entries(repo, repo, false).contains(".git/")) throw new AssertionError();
      contains(Local.status(repo), "Untracked");
      rejects(() -> Local.commit(repo, "not staged"));
      contains(Local.stage(repo), "Staged additions");
      rejects(() -> Local.commit(repo, "  "));
      Files.writeString(file.toPath(), "second\n");
      Local.commit(repo, "initial");
      contains(Local.status(repo), "Modified");
      contains(Local.stage(repo), "Staged modifications");
      Local.commit(repo, "edit");
      Files.delete(file.toPath());
      contains(Local.stage(repo), "Staged deletions");
      Local.commit(repo, "delete");
      contains(Local.status(repo), "clean");
      String log = Local.log(repo);
      contains(log, "initial");
      contains(log, "delete");
      Local.init(root, "second", null);
      contains(Local.entries(root, root, true).toString(), "[mobile, second]");
      System.out.println(
          "Git: init, selection, paths, file I/O, status, staging, commits, history passed");
      if (args.length > 0) {
        File clone = Local.init(root, "clone", args[0]);
        contains(Local.status(clone), "clean");
        contains(Local.log(clone), "Latest commits");
        System.out.println("Git: HTTPS clone passed");
      }
    } finally {
      try (Stream<Path> paths = Files.walk(home)) {
        for (Path p : paths.sorted(Comparator.reverseOrder()).toArray(Path[]::new)) Files.delete(p);
      }
    }
  }
}
