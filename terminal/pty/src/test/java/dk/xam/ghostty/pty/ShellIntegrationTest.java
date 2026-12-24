package dk.xam.ghostty.pty;

import dk.xam.ghostty.vt.SemanticPrompt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

@EnabledOnOs({OS.LINUX, OS.MAC})
class ShellIntegrationTest {
    @TempDir Path home;

    @Test void leavesOtherInvocationsAlone() {
        var auto = ShellIntegration.AUTO;
        assertFalse(auto.applies(new String[]{"/bin/sh"}, Map.of()));
        assertFalse(auto.applies(new String[]{"bash", "-ic", "ls"}, Map.of()));
        assertFalse(auto.applies(new String[]{"zsh", "script"}, Map.of()));
        assertFalse(auto.applies(new String[]{"fish", "--no-config"}, Map.of()));
        assertFalse(auto.applies(new String[]{"bash"}, Map.of("GHOSTTY_BASH_INJECT", "1")));
        assertFalse(ShellIntegration.OFF.applies(new String[]{"zsh", "-i"}, Map.of()));
    }

    @Test void manualExposesTheScriptsUntilClose() throws Exception {
        Path resources;
        try (var session = new PtySession(100, 8).shellIntegration(ShellIntegration.MANUAL)) {
            session.start(Map.of(), "/bin/sh", "-c", "printf '\\033]2;%s\\007' \"$GHOSTTY_RESOURCES_DIR\"");
            session.completion().toCompletableFuture().get(5, TimeUnit.SECONDS);
            resources = Path.of(session.status().title());
            assertTrue(Files.isRegularFile(resources.resolve("shell-integration/zsh/.zshenv")));
            assertNull(session.status().prompt());
        }
        assertFalse(Files.exists(resources));
    }

    private static String screen(PtySession session) {
        try (var state = session.terminal().createRenderState()) {
            state.update();
            String text = session.status().toString();
            for (int i = 0; i < state.rows(); i++) text += "\n" + state.row(i).text();
            return text;
        }
    }

    static Stream<String> shells() {
        return Stream.of("/bin/bash", "/bin/zsh", "/opt/homebrew/bin/bash", "/opt/homebrew/bin/fish", "/usr/bin/fish")
                .filter(shell -> Files.isExecutable(Path.of(shell)))
                .filter(shell -> !shell.equals("/bin/bash") || !System.getProperty("os.name").equals("Mac OS X"));
    }

    @ParameterizedTest @Timeout(20)
    @MethodSource("shells")
    void interactiveShellReportsDirectoryAndExitCode(String shell) throws Exception {
        var config = Files.createDirectory(home.resolve("config"));
        var zdot = Files.createDirectory(home.resolve("zdot"));
        var fish = Files.createDirectories(config.resolve("fish"));
        Files.writeString(home.resolve(".bashrc"), "echo bash >> \"$HOME/started\"\n");
        Files.writeString(zdot.resolve(".zshrc"), "echo zsh >> \"$HOME/started\"\n");
        Files.writeString(fish.resolve("config.fish"), "echo fish >> \"$HOME/started\"\nfunction fish_prompt; printf '\\033]2;ready\\007'; end\n");
        var ready = new CountDownLatch(1);
        var failed = new CountDownLatch(1);
        var output = new AtomicBoolean();
        try (var session = new PtySession(100, 12)) {
            session.onStatusChanged(status -> {
                var event = status.prompt();
                if (event == null) return;
                if (!status.cwd().isEmpty() && (!shell.endsWith("fish") || status.title().equals("ready"))) ready.countDown();
                if (event.kind() == SemanticPrompt.Kind.OUTPUT_START) output.set(true);
                if (Integer.valueOf(1).equals(event.exitCode())) failed.countDown();
            });
            session.start(Map.of("HOME", home.toString(), "ZDOTDIR", zdot.toString(),
                    "XDG_CONFIG_HOME", config.toString(), "XDG_DATA_HOME", home.toString(),
                    "HISTFILE", home.resolve("history").toString(), "SHELL", shell), shell, "-i");
            assertTrue(ready.await(6, TimeUnit.SECONDS), () -> screen(session));
            session.send("cd /; false\r".getBytes(StandardCharsets.UTF_8));
            assertTrue(failed.await(6, TimeUnit.SECONDS), () -> screen(session));
            session.send("exit\r".getBytes(StandardCharsets.UTF_8));
            session.completion().toCompletableFuture().get(5, TimeUnit.SECONDS);
            assertTrue(output.get());
            assertTrue(session.status().cwd().endsWith("/"), session.status().cwd());
            assertEquals(Path.of(shell).getFileName() + "\n", Files.readString(home.resolve("started")));
        }
    }
}
