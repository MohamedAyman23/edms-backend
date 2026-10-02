package com.almanara.edms.document.engine.service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Stand-in for a hung LibreOffice process, launched by
 * DocumentConversionServiceTest in a separate JVM.
 * <ul>
 * <li>{@code hang <argFile> <pidFile>}: floods stdout, starts a child
 * process, records both PIDs, then sleeps — like soffice spawning
 * soffice.bin and hanging.</li>
 * <li>{@code sleep}: just sleeps (the child).</li>
 * </ul>
 * The classpath is passed through a java {@code @argfile}: the test
 * classpath is longer than the Windows command-line limit.
 */
public final class ConversionStub {

    private ConversionStub() {
    }

    public static void main(String[] args) throws Exception {
        if (args[0].equals("hang")) {
            // more than a pipe buffer: would block forever if output were read via a pipe
            String line = "x".repeat(1023) + "\n";
            for (int i = 0; i < 2048; i++) {
                System.out.print(line);
            }
            System.out.flush();

            Process child = new ProcessBuilder(command(Path.of(args[1]), "sleep")).start();
            Files.write(Path.of(args[2]), List.of(
                    String.valueOf(ProcessHandle.current().pid()), String.valueOf(child.pid())));
        }
        Thread.sleep(120_000);
    }

    /** Command line that starts this stub in a new JVM with the current classpath. */
    static List<String> command(Path argFile, String... stubArgs) {
        List<String> cmd = new java.util.ArrayList<>(List.of(
                ProcessHandle.current().info().command().orElseThrow(),
                "@" + argFile,
                ConversionStub.class.getName()));
        cmd.addAll(List.of(stubArgs));
        return cmd;
    }

    /** Writes a java @argfile holding the current classpath. */
    static Path writeArgFile(Path dir) throws java.io.IOException {
        String classpath = System.getProperty("java.class.path").replace('\\', '/');
        return Files.writeString(dir.resolve("stub.args"), "-cp \"" + classpath + "\"\n");
    }
}
