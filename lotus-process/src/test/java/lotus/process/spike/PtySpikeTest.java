package lotus.process.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import lotus.process.Exit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

/** The spike's claims, checked on every build where a pty exists. */
@EnabledOnOs({OS.MAC, OS.LINUX})
class PtySpikeTest {

    @Test
    void aShellOnAPtyDoesWhatATerminalNeedsAndLeavesNothingBehind() throws Exception {
        assumeTrue(Files.isExecutable(Path.of("/bin/bash")), "needs /bin/bash");
        var report = PtySpike.run(20, new PrintStream(OutputStream.nullOutputStream()));

        assertThat(report.tty()).as("the shell's controlling terminal").matches("/dev/(ttys|pts/)\\d+");
        assertThat(report.sizeBefore()).isEqualTo("24 80");
        assertThat(report.sizeAfter()).isEqualTo("40 132");
        assertThat(report.winch()).as("SIGWINCH after a resize").isTrue();
        assertThat(report.interrupted()).as("^C reaches the foreground job").isTrue();
        assertThat(report.transcript()).contains("café ✓");
        assertThat(report.exit()).isEqualTo(new Exit.Exited(7));

        assertThat(report.stopped()).isEqualTo(new Exit.Killed(1));
        assertThat(report.jobSurvivedStop()).as("a background job outlives stop").isFalse();

        assertThat(report.holderShell()).isEqualTo(new Exit.Exited(0));
        assertThat(report.holderKeptSlaveOpen()).as("macOS revokes the tty, Linux does not")
                .isEqualTo(!PtySpike.MAC);

        assertThat(report.fdsAfter()).isEqualTo(report.fdsBefore());
        assertThat(report.threadsAfter()).isEqualTo(report.threadsBefore());
        assertThat(report.childrenAfter()).isZero();
    }
}
