package dk.xam.ghostty.pty;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Map;

/** How a local PTY makes Ghostty's bundled startup scripts available to its child. */
public enum ShellIntegration {
    /** Inject into recognized interactive Bash, Zsh and Fish invocations on Unix. */
    AUTO,
    /** Set GHOSTTY_RESOURCES_DIR for user-managed startup files without injecting hooks. */
    MANUAL,
    /** Do not change the command or shell integration environment. */
    OFF;

    private static final String[] SCRIPTS = {
            "bash/ghostty.bash", "bash/bash-preexec.sh", "zsh/.zshenv", "zsh/ghostty-integration",
            "fish/vendor_conf.d/ghostty-shell-integration.fish"
    };

    boolean applies(String[] command, Map<String, String> env) {
        if (this == OFF || java.io.File.separatorChar != '/') return false;
        if (this == MANUAL) return true;
        String shell = Path.of(command[0]).getFileName().toString();
        if (!shell.equals("bash") && !shell.equals("zsh") && !shell.equals("fish")) return false;
        // Apple's patched Bash ignores ENV in POSIX mode; launching it with --posix would skip .bashrc.
        if (shell.equals("bash") && System.getProperty("os.name").equals("Mac OS X")) {
            Path executable = Path.of(command[0]);
            if (command[0].equals("bash")) {
                for (String dir : env.getOrDefault("PATH", "/bin:/usr/bin").split(":")) {
                    executable = Path.of(dir, "bash");
                    if (Files.isExecutable(executable)) break;
                }
            }
            try {
                if (Files.isSameFile(executable, Path.of("/bin/bash"))) return false;
            } catch (IOException unavailable) {
                return false;
            }
        }
        if (env.containsKey("GHOSTTY_BASH_INJECT") || env.containsKey("GHOSTTY_ZSH_ZDOTDIR")
                || env.containsKey("GHOSTTY_SHELL_INTEGRATION_XDG_DIR")) return false;
        // Never reinterpret a script, -c command, POSIX shell or unknown startup option.
        for (int i = 1; i < command.length; i++) {
            String arg = command[i];
            if (arg.matches("-[il]+") || arg.equals("--login")) continue;
            if (shell.equals("fish") && arg.equals("--interactive")) continue;
            if (shell.equals("bash") && (arg.equals("--norc") || arg.equals("--noprofile"))) continue;
            return false;
        }
        return true;
    }

    String[] prepare(Path resources, String[] command, Map<String, String> env) throws IOException {
        Path scripts = resources.resolve("shell-integration");
        for (String file : SCRIPTS) {
            Path target = scripts.resolve(file);
            Files.createDirectories(target.getParent());
            try (var source = ShellIntegration.class.getResourceAsStream("/shell-integration/" + file)) {
                if (source == null) throw new IOException("Missing Ghostty shell resource: " + file);
                Files.copy(source, target);
            }
        }
        // No Ghostty executable, ssh/sudo wrappers or PATH changes in an embedded terminal.
        env.put("GHOSTTY_SHELL_FEATURES", "title");
        if (this == MANUAL) {
            env.put("GHOSTTY_RESOURCES_DIR", resources.toString());
            return command;
        }
        // Avoid also sourcing the outer terminal's scripts from a manual dotfile hook.
        env.remove("GHOSTTY_RESOURCES_DIR");
        switch (Path.of(command[0]).getFileName().toString()) {
            case "zsh" -> {
                String previous = env.put("ZDOTDIR", scripts.resolve("zsh").toString());
                if (previous != null) env.put("GHOSTTY_ZSH_ZDOTDIR", previous);
            }
            case "fish" -> {
                env.put("GHOSTTY_SHELL_INTEGRATION_XDG_DIR", scripts.toString());
                env.put("XDG_DATA_DIRS", scripts + ":" + env.getOrDefault("XDG_DATA_DIRS", "/usr/local/share:/usr/share"));
            }
            case "bash" -> {
                // Upstream's ENV script leaves POSIX mode and replays normal startup files.
                var args = new ArrayList<String>();
                args.add(command[0]);
                args.add("--posix");
                String flags = "1";
                for (int i = 1; i < command.length; i++) {
                    String arg = command[i];
                    if (arg.equals("--norc") || arg.equals("--noprofile")) flags += " " + arg;
                    else args.add(arg);
                }
                env.put("GHOSTTY_BASH_INJECT", flags);
                String previous = env.put("ENV", scripts.resolve("bash/ghostty.bash").toString());
                if (previous != null) env.put("GHOSTTY_BASH_ENV", previous);
                if (!env.containsKey("HISTFILE") && env.containsKey("HOME")) {
                    env.put("HISTFILE", env.get("HOME") + "/.bash_history");
                    env.put("GHOSTTY_BASH_UNEXPORT_HISTFILE", "1");
                }
                return args.toArray(String[]::new);
            }
        }
        return command;
    }

    static void cleanup(Path resources) throws IOException {
        if (resources == null) return;
        try (var files = Files.walk(resources)) {
            for (Path path : files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        }
    }
}
