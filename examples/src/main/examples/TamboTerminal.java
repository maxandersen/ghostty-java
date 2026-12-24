//JAVA 25+
//DEPS dk.xam.ghostty:ghostty-tamboui:0.1.0-SNAPSHOT
//DEPS dk.xam.ghostty:ghostty-vt-natives:0.1.0-SNAPSHOT
//DEPS dev.tamboui:tamboui-toolkit:0.7.0
//RUNTIME_OPTIONS --enable-native-access=ALL-UNNAMED

package examples;

import dev.tamboui.buffer.Buffer;
import dev.tamboui.layout.Rect;
import dev.tamboui.terminal.Frame;
import dev.tamboui.toolkit.element.RenderContext;
import dk.xam.ghostty.tamboui.TerminalWidget;
import dk.xam.ghostty.vt.GhosttyTerminal;

import java.io.IOException;

import static dev.tamboui.toolkit.Toolkit.panel;
import static dev.tamboui.toolkit.Toolkit.widget;

/** Render the final screen of a byte stream inside a TamboUI panel. Pass - to read stdin. */
public class TamboTerminal {
    public static void main(String[] args) throws IOException {
        try (var terminal = GhosttyTerminal.create(48, 5);
             var view = new TerminalWidget(terminal)) {
            if (args.length == 0) {
                terminal.write("\033[1mRelease build\033[0m  /  世界\r\n\r\n");
                terminal.write("Compiling 10%\r\033[2K\033[32m✓\033[0m Compiled\r\n");
                terminal.write("Testing   50%\r\033[2K\033[32m✓\033[0m Tests passed\r\n");
            } else if (args.length == 1 && args[0].equals("-")) {
                byte[] chunk = new byte[8192];
                int n;
                while ((n = System.in.read(chunk)) != -1) terminal.write(chunk, 0, n);
            } else {
                throw new IllegalArgumentException("Usage: TamboTerminal [-]");
            }
            view.finishOutput();
            var panel = panel(" Ghostty ", widget(view)).rounded();
            var buffer = Buffer.empty(Rect.of(terminal.columns() + 2, terminal.rows() + 2));
            panel.render(Frame.forTesting(buffer), buffer.area(), RenderContext.empty());
            System.out.println(buffer.toAnsiString());
        }
    }
}
