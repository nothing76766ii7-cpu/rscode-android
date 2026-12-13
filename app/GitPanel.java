package dev.rscode.mobile;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Typeface;
import android.text.InputType;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.Status;
import org.eclipse.jgit.lib.PersonIdent;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.util.FS;
import org.eclipse.jgit.util.FS_POSIX;

/** Local source control. Only saved files in filesDir/projects are visible to Git. */
public final class GitPanel {
  private final Activity activity;
  private final Consumer<File> openFile;
  private final ExecutorService worker = Executors.newSingleThreadExecutor();
  private final File projects;
  private AlertDialog panel, child;
  private TextView heading, output;
  private LinearLayout commands;
  private File selected;
  private boolean busy, disposed;

  public GitPanel(Activity activity, Consumer<File> openFile) {
    this.activity = activity;
    this.openFile = openFile;
    projects = new File(activity.getFilesDir(), "projects");
  }

  public void dispose() {
    disposed = true;
    if (child != null) child.dismiss();
    if (panel != null) panel.dismiss();
    worker.shutdownNow();
  }

  private boolean alive() {
    return !disposed && !activity.isFinishing() && !activity.isDestroyed();
  }

  private LinearLayout column() {
    LinearLayout layout = new LinearLayout(activity);
    layout.setOrientation(LinearLayout.VERTICAL);
    int pad = Math.round(14 * activity.getResources().getDisplayMetrics().density);
    layout.setPadding(pad, 0, pad, pad);
    return layout;
  }

  private LinearLayout row() {
    LinearLayout row = new LinearLayout(activity);
    commands.addView(row);
    return row;
  }

  private void button(LinearLayout row, String label, boolean needsRepo, Runnable command) {
    Button b = new Button(activity);
    b.setAllCaps(false);
    b.setText(label);
    b.setTextSize(14);
    b.setEnabled(!busy && (!needsRepo || selected != null));
    b.setOnClickListener(v -> command.run());
    row.addView(b, new LinearLayout.LayoutParams(0, -2, 1));
  }

  private void controls() {
    heading.setText(selected == null ? "No project selected" : selected.getName());
    commands.removeAllViews();
    LinearLayout r = row();
    button(r, "Projects", false, () -> listProjects(true));
    button(r, "Init", false, () -> create(false));
    button(r, "Clone", false, () -> create(true));
    r = row();
    button(
        r,
        "New file",
        true,
        () ->
            prompt(
                "New file",
                "Relative path, e.g. src/Main.java",
                path -> run("Creating", () -> Local.createFile(selected, path), this::open)));
    button(r, "Open file", true, () -> browse(selected));
    button(r, "Status", true, this::status);
    r = row();
    button(
        r, "Stage all", true, () -> run("Staging", () -> Local.stage(selected), output::setText));
    button(
        r,
        "Commit",
        true,
        () ->
            prompt(
                "Commit staged files",
                "Commit message",
                message ->
                    run("Committing", () -> Local.commit(selected, message), output::setText)));
    button(
        r, "Log", true, () -> run("Reading history", () -> Local.log(selected), output::setText));
  }

  public void show() {
    if (!alive() || (panel != null && panel.isShowing())) return;
    if (busy) {
      Toast.makeText(activity, "Git operation still running", Toast.LENGTH_SHORT).show();
      return;
    }
    LinearLayout body = column();
    heading = new TextView(activity);
    heading.setTextSize(18);
    heading.setTextColor(0xff70d9c9);
    body.addView(heading);
    commands = new LinearLayout(activity);
    commands.setOrientation(LinearLayout.VERTICAL);
    body.addView(commands);
    TextView hint = new TextView(activity);
    hint.setText("Save editor changes before staging. Commits stay on this device.");
    body.addView(hint);
    output = new TextView(activity);
    output.setTypeface(Typeface.MONOSPACE);
    output.setTextIsSelectable(true);
    body.addView(output);
    ScrollView scroll = new ScrollView(activity);
    scroll.addView(body);
    panel =
        new AlertDialog.Builder(activity)
            .setTitle("Source control")
            .setView(scroll)
            .setNegativeButton("Close", null)
            .show();
    listProjects(false);
  }

  private <T> void run(String label, Callable<T> job, Consumer<T> done) {
    if (!alive() || busy) return;
    busy = true;
    controls();
    output.setText(label + "…");
    worker.execute(
        () -> {
          try {
            T value = job.call();
            activity.runOnUiThread(() -> finish(() -> done.accept(value)));
          } catch (Exception | LinkageError e) {
            String error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            activity.runOnUiThread(() -> finish(() -> output.setText(label + " failed: " + error)));
          }
        });
  }

  private void finish(Runnable callback) {
    busy = false;
    if (!alive() || !panel.isShowing()) return;
    controls();
    callback.run();
  }

  private void prompt(String title, String hint, Consumer<String> answer) {
    EditText field = new EditText(activity);
    field.setSingleLine(true);
    field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
    field.setHint(hint);
    child =
        new AlertDialog.Builder(activity)
            .setTitle(title)
            .setView(field)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("OK", (d, which) -> answer.accept(field.getText().toString().trim()))
            .show();
  }

  private void choose(String title, List<String> names, Consumer<String> answer) {
    child =
        new AlertDialog.Builder(activity)
            .setTitle(title)
            .setItems(names.toArray(new String[0]), (d, i) -> answer.accept(names.get(i)))
            .setNegativeButton("Cancel", null)
            .show();
  }

  private void listProjects(boolean chooseProject) {
    run(
        "Reading projects",
        () -> {
          Local.prepare(projects);
          return Local.entries(projects, projects, true);
        },
        names -> {
          if (names.isEmpty()) {
            selected = null;
            controls();
            output.setText("Init a new project or clone a public HTTPS repository.");
          } else if (chooseProject || selected == null || !names.contains(selected.getName())) {
            output.setText("Choose a project.");
            if (names.size() == 1) select(new File(projects, names.get(0)));
            else choose("Projects", names, name -> select(new File(projects, name)));
          } else status();
        });
  }

  private void select(File repo) {
    selected = repo;
    status();
  }

  private void status() {
    run("Reading status", () -> Local.status(selected), output::setText);
  }

  private void create(boolean clone) {
    prompt(
        "New project",
        "Folder name",
        name -> {
          Consumer<String> start =
              url ->
                  run(
                      clone ? "Cloning" : "Initializing",
                      () -> Local.init(projects, name, url),
                      this::select);
          if (clone) prompt("Clone public repository", "https://host/owner/repo.git", start);
          else start.accept(null);
        });
  }

  private void browse(File dir) {
    run(
        "Listing files",
        () -> Local.entries(selected, dir, false),
        names -> {
          output.setText(names.isEmpty() ? "No files yet." : "Choose a file to open.");
          if (!dir.equals(selected)) names.add(0, "../");
          if (names.isEmpty()) return;
          choose(
              dir.getName(),
              names,
              name -> {
                if ("../".equals(name)) browse(dir.getParentFile());
                else if (name.endsWith("/")) browse(new File(dir, name));
                else run("Opening", () -> Local.file(selected, new File(dir, name)), this::open);
              });
        });
  }

  private void open(File file) {
    panel.dismiss();
    openFile.accept(file);
  }

  static final class Local {
    static void prepare(File projects) throws IOException {
      Files.createDirectories(projects.toPath());
      if (Files.isSymbolicLink(projects.toPath())) throw new IOException("Invalid projects folder");
      // Keep JGit's config/cache out of Android's default user.home and avoid probing native git.
      FS.DETECTED.setUserHome(projects.getParentFile()).setGitSystemConfig(null);
      if (FS.DETECTED instanceof FS_POSIX) ((FS_POSIX) FS.DETECTED).setUmask(0077);
    }

    private static void component(String name) throws IOException {
      if (name.isEmpty()
          || name.equals(".")
          || name.equals("..")
          || name.equalsIgnoreCase(".git")
          || name.contains("/")
          || name.contains("\\")
          || name.matches("(?s).*\\p{Cntrl}.*"))
        throw new IOException("Invalid name or reserved Git path");
    }

    private static void check(File root, File target) throws IOException {
      if (Files.isSymbolicLink(root.toPath())
          || !target.toPath().startsWith(root.toPath())
          || !target.getCanonicalFile().toPath().startsWith(root.getCanonicalFile().toPath()))
        throw new IOException("Only regular project paths are allowed");
      for (File f = target; !f.equals(root); f = f.getParentFile()) {
        component(f.getName());
        if (Files.isSymbolicLink(f.toPath())) throw new IOException("Symbolic link not supported");
      }
    }

    static List<String> entries(File root, File dir, boolean projects) throws IOException {
      check(root, dir);
      File[] files = dir.listFiles();
      if (files == null) throw new IOException("Cannot read folder");
      List<String> names = new ArrayList<>();
      for (File f : files) {
        if (Files.isSymbolicLink(f.toPath()) || ".git".equalsIgnoreCase(f.getName())) continue;
        if (projects) {
          File metadata = new File(f, ".git");
          if (metadata.isDirectory() && !Files.isSymbolicLink(metadata.toPath()))
            names.add(f.getName());
        } else if (f.isDirectory()) names.add(f.getName() + "/");
        else if (f.isFile()) names.add(f.getName());
      }
      Collections.sort(names);
      return names;
    }

    static File init(File projects, String name, String url) throws Exception {
      component(name);
      if (url != null) {
        URI uri = new URI(url);
        if (!"https".equals(uri.getScheme())
            || uri.getHost() == null
            || uri.getUserInfo() != null
            || uri.getQuery() != null
            || uri.getFragment() != null
            || uri.getPath().length() < 2)
          throw new IOException("Enter a public HTTPS Git URL without credentials or parameters");
      }
      File repo = new File(projects, name);
      Files.createDirectory(repo.toPath());
      try (Git git =
          url == null
              ? Git.init().setDirectory(repo).call()
              : Git.cloneRepository()
                  .setURI(url)
                  .setDirectory(repo)
                  .setTimeout(45)
                  .setCloneSubmodules(false)
                  .call()) {
        return git.getRepository().getWorkTree();
      } catch (Exception | LinkageError e) {
        // Only remove the freshly created directory if JGit left it empty.
        repo.delete();
        throw e;
      }
    }

    static File file(File repo, File file) throws IOException {
      check(repo, file);
      if (!file.isFile()) throw new IOException("Not a regular file");
      return file;
    }

    static File createFile(File repo, String path) throws IOException {
      for (String part : path.split("/", -1)) component(part);
      File file = new File(repo, path);
      check(repo, file);
      Files.createDirectories(file.getParentFile().toPath());
      Files.createFile(file.toPath());
      return file;
    }

    private static void group(StringBuilder result, String label, Set<String> paths) {
      if (paths.isEmpty()) return;
      result.append('\n').append(label).append(" (").append(paths.size()).append(")\n");
      int count = 0;
      for (String path : new TreeSet<>(paths)) {
        if (count++ == 100) {
          result.append("…\n");
          break;
        }
        result.append(path).append('\n');
      }
    }

    static String status(File repo) throws Exception {
      try (Git git = Git.open(repo)) {
        Status s = git.status().call();
        StringBuilder result =
            new StringBuilder("Branch: ").append(git.getRepository().getBranch()).append('\n');
        if (s.isClean()) result.append("Working tree clean\n");
        group(result, "Staged additions", s.getAdded());
        group(result, "Staged modifications", s.getChanged());
        group(result, "Staged deletions", s.getRemoved());
        group(result, "Modified", s.getModified());
        group(result, "Deleted", s.getMissing());
        group(result, "Untracked", s.getUntracked());
        group(result, "Conflicts", s.getConflicting());
        return result.toString();
      }
    }

    static String stage(File repo) throws Exception {
      try (Git git = Git.open(repo)) {
        if (!git.status().call().getConflicting().isEmpty())
          throw new IOException("Resolve conflicts first");
        git.add().addFilepattern(".").call();
        git.add().addFilepattern(".").setUpdate(true).call();
      }
      return status(repo);
    }

    static String commit(File repo, String message) throws Exception {
      if (message.trim().isEmpty()) throw new IOException("Enter a commit message");
      try (Git git = Git.open(repo)) {
        Status s = git.status().call();
        if (s.getAdded().isEmpty() && s.getChanged().isEmpty() && s.getRemoved().isEmpty())
          throw new IOException("No staged changes");
        PersonIdent author = new PersonIdent("RSCode Mobile", "local@rscode.invalid");
        RevCommit commit =
            git.commit()
                .setAuthor(author)
                .setCommitter(author)
                .setAllowEmpty(false)
                .setMessage(message.trim())
                .call();
        return "Committed " + line(commit);
      }
    }

    private static String line(RevCommit commit) {
      return commit.name().substring(0, 8) + "  " + commit.getShortMessage() + "\n";
    }

    static String log(File repo) throws Exception {
      try (Git git = Git.open(repo)) {
        if (git.getRepository().resolve("HEAD") == null) return "No commits yet";
        StringBuilder out = new StringBuilder("Latest commits\n");
        for (RevCommit commit : git.log().setMaxCount(30).call()) out.append(line(commit));
        return out.toString();
      }
    }
  }
}
