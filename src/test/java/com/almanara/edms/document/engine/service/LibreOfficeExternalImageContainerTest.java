package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.sun.net.httpserver.HttpServer;

/**
 * E8b, against the real LibreOffice of the application image: a linked image over HTTP is fetched and embedded when a
 * document is converted as it is, and is neither fetched nor embedded once {@link ExternalResourceStripper} has run.
 * Skipped when Docker, or the image holding LibreOffice, is not available (set EDMS_LO_TEST_IMAGE to use another
 * image; the default is the compose-built application image).
 */
class LibreOfficeExternalImageContainerTest {

    private static final String IMAGE = System.getenv().getOrDefault("EDMS_LO_TEST_IMAGE",
            "almanara-edms-master-data-app:latest");

    /** A 40x40 red PNG. */
    private static final byte[] PNG = redPng();

    private static byte[] redPng() {
        try {
            java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(40, 40,
                    java.awt.image.BufferedImage.TYPE_INT_RGB);
            java.awt.Graphics2D graphics = image.createGraphics();
            graphics.setColor(java.awt.Color.RED);
            graphics.fillRect(0, 0, 40, 40);
            graphics.dispose();
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            javax.imageio.ImageIO.write(image, "png", out);
            return out.toByteArray();
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @TempDir
    Path work;

    private HttpServer server;
    private final List<String> requests = new CopyOnWriteArrayList<>();

    @BeforeEach
    void startImageServer() throws Exception {
        assumeTrue(run(List.of("docker", "image", "inspect", IMAGE), 60).exit == 0,
                "Docker or image " + IMAGE + " is not available");
        // Loopback only: Docker Desktop forwards host.docker.internal to the host's loopback, and an all-interfaces
        // bind would expose the server to the LAN for the test's duration. Where the container cannot reach it (e.g.
        // native Linux Docker, whose host-gateway is the bridge address), the fetch controls below fail the test.
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            requests.add(exchange.getRequestURI().getPath());
            exchange.getResponseHeaders().add("Content-Type", "image/png");
            exchange.sendResponseHeaders(200, PNG.length);
            exchange.getResponseBody().write(PNG);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopImageServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    private record Result(int exit, String output) {
    }

    private static Result run(List<String> command, long timeoutSeconds) throws Exception {
        Process process;
        try {
            process = new ProcessBuilder(command).redirectErrorStream(true).start();
        } catch (java.io.IOException e) {
            return new Result(-1, e.getMessage());
        }
        byte[] output = process.getInputStream().readAllBytes();
        if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            return new Result(-2, "timeout");
        }
        return new Result(process.exitValue(), new String(output, StandardCharsets.UTF_8));
    }

    /** Converts {@code document} to PDF inside the image with the flags DocumentConversionService uses. */
    private byte[] convertInContainer(byte[] document, String extension) throws Exception {
        return convertInContainer(document, extension, "pdf");
    }

    private byte[] convertInContainer(byte[] document, String extension, String targetFormat) throws Exception {
        Path dir = Files.createTempDirectory(work, "conv-");
        Files.write(dir.resolve("input." + extension), document);
        String script = "d=$(mktemp -d /tmp/edms-convert-XXXXXX); cp /work/input." + extension + " $d/; "
                + "timeout 100 soffice -env:UserInstallation=file://$d/profile --headless --norestore --nologo "
                + "--nofirststartwizard --convert-to " + targetFormat + " --outdir $d $d/input." + extension
                + " >/dev/null 2>&1; cp $d/input." + targetFormat + " /work/out." + targetFormat
                + "; chmod a+rw /work/out." + targetFormat;
        Result result = run(List.of("docker", "run", "--rm", "--add-host", "host.docker.internal:host-gateway",
                "--entrypoint", "sh", "-v", dir.toAbsolutePath() + ":/work", IMAGE, "-c", script), 150);
        assertThat(result.exit).as("docker run: " + result.output).isZero();
        return Files.readAllBytes(dir.resolve("out." + targetFormat));
    }

    private int imageObjects(byte[] pdf) {
        var matcher = Pattern.compile("/Subtype\\s*/Image").matcher(new String(pdf, StandardCharsets.ISO_8859_1));
        int count = 0;
        while (matcher.find()) {
            count++;
        }
        return count;
    }

    private String url(String name) {
        return "http://host.docker.internal:" + server.getAddress().getPort() + "/" + name;
    }

    // ------------------------------------------------------------ DOCX

    @Test
    void aLinkedImageInADocxIsFetchedWhenConvertedAsIsButNotAfterStripping() throws Exception {
        byte[] source = OoxmlLinkFixtures.docxLinkedImage(url("raw-docx.png"));

        byte[] unstripped = convertInContainer(source, "docx");
        // the control: this is why the fix is needed (and proves the harness can see a fetch at all)
        assertThat(requests).contains("/raw-docx.png");
        assertThat(imageObjects(unstripped)).isPositive();

        requests.clear();
        byte[] stripped = convertInContainer(ExternalResourceStripper.strip(source), "docx");

        assertThat(requests).isEmpty();
        assertThat(imageObjects(stripped)).isZero();
        assertThat(stripped).isNotEmpty();
    }

    // ------------------------------------------------------------ XLSX

    @Test
    void aLinkedImageInAnXlsxIsFetchedWhenConvertedAsIsButNotAfterStripping() throws Exception {
        byte[] source = OoxmlLinkFixtures.xlsxLinkedImage(url("raw-xlsx.png"));

        byte[] unstripped = convertInContainer(source, "xlsx");
        assertThat(requests).contains("/raw-xlsx.png");
        assertThat(imageObjects(unstripped)).isPositive();

        requests.clear();
        byte[] stripped = convertInContainer(ExternalResourceStripper.strip(source), "xlsx");

        assertThat(requests).isEmpty();
        assertThat(imageObjects(stripped)).isZero();
        assertThat(stripped).isNotEmpty();
    }

    @Test
    void anExternalWorkbookFormulaStillRendersItsCachedValueAfterStripping() throws Exception {
        // reachability control, so that "no request" below cannot come from a server the container cannot reach
        convertInContainer(OoxmlLinkFixtures.docxLinkedImage(url("probe.png")), "docx");
        assertThat(requests).contains("/probe.png");
        requests.clear();

        byte[] source = OoxmlLinkFixtures.xlsxExternalWorkbookFormula(url("ext.xlsx"));

        String asIs = new String(convertInContainer(source, "xlsx", "csv"), StandardCharsets.UTF_8).trim();
        String stripped = new String(convertInContainer(ExternalResourceStripper.strip(source), "xlsx", "csv"),
                StandardCharsets.UTF_8).trim();

        assertThat(asIs).isEqualTo("CACHED");
        assertThat(stripped).isEqualTo("CACHED"); // not #NAME?: the external link path is kept
        assertThat(requests).isEmpty(); // and LibreOffice never follows it
    }
}
