package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.spy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

/** E8b: the file handed to LibreOffice is the stripped copy; the caller's rendered bytes are untouched. */
class DocumentConversionExternalResourceTest {

    private final DocumentConversionService service = new DocumentConversionService();

    @BeforeEach
    void configure() {
        // values Spring injects from app.libreoffice.*
        ReflectionTestUtils.setField(service, "libreOfficeBinary", "soffice");
        ReflectionTestUtils.setField(service, "timeoutSeconds", 120L);
    }

    /** Runs toPdf with a stand-in for soffice that records the input file it was given and "produces" a PDF. */
    private byte[] convertedInput(byte[] source, String extension) throws Exception {
        DocumentConversionService spy = spy(service);
        byte[][] seen = new byte[1][];
        doAnswer(inv -> {
            List<String> cmd = inv.getArgument(0);
            Path input = Path.of(cmd.get(cmd.size() - 1));
            seen[0] = Files.readAllBytes(input);
            Files.write(input.resolveSibling("input.pdf"), new byte[] { '%', 'P', 'D', 'F' });
            return 0;
        }).when(spy).run(any(), any(), any());

        assertThat(spy.toPdf(source, extension)).isNotEmpty();
        return seen[0];
    }

    private boolean hasExternalNonHyperlink(byte[] ooxml) throws Exception {
        for (var e : OoxmlLinkFixtures.entries(ooxml).entrySet()) {
            if (e.getKey().endsWith(".rels")) {
                String rels = new String(e.getValue(), java.nio.charset.StandardCharsets.UTF_8);
                for (String tag : rels.split("<Relationship ")) {
                    if (tag.contains("TargetMode=\"External\"") && !tag.contains("/hyperlink\"")
                            && !tag.contains("/externalLinkPath\"")) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    @ParameterizedTest
    @ValueSource(strings = { "docx", "xlsx" })
    void libreOfficeReceivesAPackageWithoutExternalRelationshipsAndTheSourceIsUntouched(String extension)
            throws Exception {
        byte[] source = extension.equals("docx") ? OoxmlLinkFixtures.richDocx() : OoxmlLinkFixtures.richXlsx();
        byte[] copy = source.clone();
        assertThat(hasExternalNonHyperlink(source)).isTrue();

        byte[] given = convertedInput(source, extension);

        assertThat(hasExternalNonHyperlink(given)).isFalse();
        // the hyperlink survived the stripping
        Map<String, byte[]> parts = OoxmlLinkFixtures.entries(given);
        assertThat(parts.values()).anySatisfy(content -> assertThat(new String(content,
                java.nio.charset.StandardCharsets.UTF_8)).contains("https://example.com/page"));
        assertThat(source).isEqualTo(copy);
    }

    @Test
    void aPackageWithoutExternalRelationshipsIsConvertedAsIs() throws Exception {
        byte[] plain = OoxmlLinkFixtures.zip(Map.of("[Content_Types].xml", OoxmlLinkFixtures.bytes("<Types/>")));

        assertThat(convertedInput(plain, "docx")).isEqualTo(plain);
    }
}
