package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.spy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;

class DocumentConversionServiceTest {

    private final DocumentConversionService service = new DocumentConversionService();

    @TempDir
    Path tempDir;

    @BeforeEach
    void configure() {
        // values Spring injects from app.libreoffice.*
        ReflectionTestUtils.setField(service, "libreOfficeBinary", "soffice");
        ReflectionTestUtils.setField(service, "timeoutSeconds", 120L);
    }

    // D12: a hung process that floods its output must still hit the timeout,
    // and the whole process tree must be killed
    @Test
    void timeoutIsEnforcedAndProcessTreeIsKilled() throws Exception {
        // Own directory instead of @TempDir: on Windows the killed processes'
        // handle on soffice.log can outlive them briefly, which would fail
        // JUnit's strict @TempDir deletion. Cleaned up best-effort, like
        // DocumentConversionService itself.
        Path workDir = Files.createTempDirectory("edms-convert-test-");
        try {
            Path pidFile = workDir.resolve("pids.txt");
            Path argFile = ConversionStub.writeArgFile(workDir);
            List<String> cmd = ConversionStub.command(argFile, "hang", argFile.toString(), pidFile.toString());

            long started = System.nanoTime();
            assertThatThrownBy(() -> service.run(cmd, workDir.resolve("soffice.log"), Duration.ofSeconds(5)))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("timed out after 5s");
            Duration elapsed = Duration.ofNanos(System.nanoTime() - started);

            // timeout + kill grace (5s) + process startup slack
            assertThat(elapsed).isLessThan(Duration.ofSeconds(20));
            assertThat(Files.size(workDir.resolve("soffice.log"))).isGreaterThan(1_000_000);

            List<String> pids = Files.readAllLines(pidFile);
            assertThat(pids).hasSize(2);
            for (String pid : pids) {
                Optional<ProcessHandle> handle = ProcessHandle.of(Long.parseLong(pid));
                handle.ifPresent(h -> h.onExit().orTimeout(10, java.util.concurrent.TimeUnit.SECONDS).join());
                assertThat(handle.map(processHandle -> processHandle.isAlive()).orElse(false))
                        .as("process " + pid + " alive").isFalse();
            }
        } finally {
            service.cleanup(workDir);
        }
    }

    @Test
    void nonZeroExitReportsProcessOutput() throws Exception {
        DocumentConversionService spy = spy(service);
        doAnswer(inv -> {
            Files.writeString(inv.<Path>getArgument(1), "boom: source file could not be loaded");
            return 3;
        }).when(spy).run(any(), any(), any());

        assertThatThrownBy(() -> spy.toPdf(new byte[] { 1 }, "xlsx"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("exit 3")
                .hasMessageContaining("boom: source file could not be loaded");
    }

    @Test
    void successfulExitWithoutPdfIsReported() throws Exception {
        DocumentConversionService spy = spy(service);
        doReturn(0).when(spy).run(any(), any(), any());

        assertThatThrownBy(() -> spy.toPdf(new byte[] { 1 }, "docx"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("produced no PDF");
    }

    // The timeout error must reach the caller, not a cleanup error
    @Test
    void timeoutErrorIsNotHiddenByCleanup() throws Exception {
        DocumentConversionService spy = spy(service);
        doThrow(new IllegalStateException("LibreOffice conversion timed out after 120s"))
                .when(spy).run(any(), any(), any());

        assertThatThrownBy(() -> spy.toPdf(new byte[] { 1 }, "xlsx"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("LibreOffice conversion timed out after 120s");
    }

    @Test
    void cleanupNeverThrows() {
        assertThatCode(() -> service.cleanup(tempDir.resolve("does-not-exist"))).doesNotThrowAnyException();
    }

    @Test
    void eachConversionGetsItsOwnProfile() throws Exception {
        DocumentConversionService spy = spy(service);
        List<List<String>> commands = new java.util.ArrayList<>();
        doAnswer(inv -> {
            commands.add(List.copyOf(inv.getArgument(0)));
            return 0;
        }).when(spy).run(any(), any(), any());

        for (int i = 0; i < 2; i++) {
            assertThatThrownBy(() -> spy.toPdf(new byte[] { 1 }, "xlsx")).hasMessageContaining("produced no PDF");
        }

        assertThat(commands).hasSize(2);
        String first = commands.get(0).get(1);
        String second = commands.get(1).get(1);
        assertThat(first).startsWith("-env:UserInstallation=file:");
        assertThat(second).startsWith("-env:UserInstallation=file:").isNotEqualTo(first);
    }
}
