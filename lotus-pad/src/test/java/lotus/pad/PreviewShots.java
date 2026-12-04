package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.kit.Theme;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;

/** Pictures of a Markdown preview beside its file, with a flowchart, a sequence, a class and a state diagram. {@code main(dir)}. */
final class PreviewShots {

    private PreviewShots() {
    }

    static final String DOC = """
            # Release flow

            How a change reaches **main**, with `mvn verify` on each push. See [the guide](docs/guide.md).

            - Branch from main
            - Push and let CI run
              - fix what fails

            ```mermaid
            flowchart TD
                A[Start] --> B{Tests pass?}
                B -- yes --> C([Merge to main])
                B -- no --> D[Fix the code]
                D --> A
                C --> E[(Release)]
            ```

            ```mermaid
            sequenceDiagram
                autonumber
                actor U as User
                participant P as Lotuspad
                participant S as Language server
                U->>P: Opens a file
                P->>+S: didOpen
                S-->>-P: diagnostics
                loop every keystroke
                    P->>S: didChange
                end
                Note right of S: answers in order
                P-)U: shows problems
            ```

            ```mermaid
            classDiagram
                class Shape {
                    <<interface>>
                    +area() double
                    +name() String
                }
                class Circle {
                    -double radius
                    +area() double
                }
                class Canvas {
                    +List~Shape~ shapes
                    +draw()
                }
                Shape <|.. Circle
                Shape <|.. Square
                Canvas "1" o-- "*" Shape : holds
                Canvas ..> Renderer : uses
                note for Renderer "Skia or headless"
            ```

            ```mermaid
            stateDiagram-v2
                [*] --> Idle
                Idle --> Working : request
                state Working {
                    [*] --> Thinking
                    Thinking --> Tool : call
                    Tool --> Thinking : result
                    Thinking --> [*]
                }
                Working --> Asking : needs approval
                state Asking <<choice>>
                Asking --> Working : allowed
                Asking --> Idle : refused
                Working --> Idle : done
                note right of Idle : waits for the user
                Idle --> [*]
            ```

            ```mermaid
            flowchart LR
                subgraph Client
                    direction TB
                    UI --> Store
                end
                subgraph Server
                    API --> DB[(Database)]
                end
                Store --> API
                Cron --> Server
            ```

            ```mermaid
            gantt
                title Release 2.0
                dateFormat YYYY-MM-DD
                axisFormat %b %d
                excludes weekends
                section Design
                    Research        :done, r1, 2026-11-02, 4d
                    Mock-ups        :active, m1, after r1, 5d
                section Build
                    Editor          :crit, e1, after m1, 8d
                    Agent           :a1, after m1, 6d
                    Feature freeze  :milestone, after e1, 0d
                section Ship
                    Docs            :d1, after a1, 3d
                    Release         :crit, after e1, 2d
            ```

            ```mermaid
            pie showData title Where the time goes
                "Reading code" : 42
                "Writing code" : 23.5
                "Tests" : 18
                "Review" : 11
                "Meetings" : 5.5
            ```

            > A quote with *emphasis*.

            | Step | Time |
            |---|---|
            | Build | 2 min |
            | Test | 5 min |
            """;

    public static void main(String[] args) throws IOException {
        var out = Path.of(args.length > 0 ? args[0] : "target/preview-shots");
        Files.createDirectories(out);
        var root = Files.createTempDirectory("preview-shots");
        Files.writeString(root.resolve("README.md"), DOC);
        for (var theme : new Theme[] {Theme.light(), Theme.dark()}) {
            var suffix = theme.darkMode() ? "-dark" : "";
            try (var text = SkiaText.of(theme.fonts().sans())) {
                var app = Headless.start(Lotuspad.program(root, theme), Size.of(1400, 4600), text, Platform.MAC, true)
                        .send(new Harness.ShowView(Harness.View.EDITOR)).settle();
                app.send(new Pad.Open(root.resolve("README.md"), true)).settle();
                app.send(new MdPreview.Open(true)).settle();
                var options = new RenderOptions(theme.background(), theme.foreground(), theme.ring(), 2);
                Files.write(out.resolve("preview" + suffix + ".png"), Snapshot.png(app.overlay(), text, options));
                System.out.println("wrote " + out.resolve("preview" + suffix + ".png"));
            }
        }
    }
}
