package lotus.agent.scope;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import lotus.agent.Skills;
import net.jqwik.api.Example;

/** Skills and commands found in the user's and the project's folders, the project's winning a name. */
class SkillFilesTest {

    @Example
    void skillsAndCommandsAreFound() throws Exception {
        var home = Files.createTempDirectory("home");
        var root = Files.createTempDirectory("project");
        try {
            Files.createDirectories(home.resolve("skills/pdf"));
            Files.writeString(home.resolve("skills/pdf/SKILL.md"), "---\nname: pdf\ndescription: Fill PDF forms\n---\nUse pdftk.\n");
            Files.writeString(home.resolve("skills/pdf/forms.md"), "Form fields.");
            Files.createDirectories(root.resolve(".claude/skills/style"));
            Files.writeString(root.resolve(".claude/skills/style/SKILL.md"), "---\ndescription: House style\n---\nShort words.\n");
            Files.createDirectories(home.resolve("commands"));
            Files.writeString(home.resolve("commands/review.md"), "Review $ARGUMENTS.");
            Files.createDirectories(root.resolve(".lotuspad/commands"));
            Files.writeString(root.resolve(".lotuspad/commands/review.md"), "---\ndescription: Our review\n---\nReview $ARGUMENTS our way.");
            var files = new SkillFiles(home, root);
            assertThat(files.skills()).extracting(Skills.Skill::name).containsExactly("pdf", "style");
            assertThat(files.commands()).containsExactly(new Skills.Command("review", "Our review", "Review $ARGUMENTS our way."));
            assertThat(files.skill("pdf", null)).contains("Use pdftk.").contains("skill's folder");
            assertThat(files.skill("pdf", "forms.md")).isEqualTo("Form fields.");
            assertThat(files.skill("pdf", "../../x")).startsWith("Error");
            assertThat(files.skill("nope", null)).contains("There are: pdf, style");
        } finally {
            for (var dir : new Path[] {home, root}) {
                try (var walk = Files.walk(dir)) {
                    walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
                }
            }
        }
    }
}
