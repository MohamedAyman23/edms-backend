package com.almanara.edms.document.signature.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** E8c: a signature must really be a PNG/JPEG of its declared type and of a bounded size. */
class SignatureImageValidatorTest {

    // ------------------------------------------------------------ accepted

    @Test
    void aValidPngIsAccepted() throws Exception {
        byte[] png = SignatureImageTestSupport.png(300, 100);

        assertThatCode(() -> SignatureImageValidator.validate(png, "image/png")).doesNotThrowAnyException();
        assertThatCode(() -> SignatureImageValidator.validate(png)).doesNotThrowAnyException();
    }

    @Test
    void aValidJpegIsAccepted() throws Exception {
        byte[] jpeg = SignatureImageTestSupport.jpeg(300, 100);

        assertThatCode(() -> SignatureImageValidator.validate(jpeg, "image/jpeg")).doesNotThrowAnyException();
        assertThatCode(() -> SignatureImageValidator.validate(jpeg)).doesNotThrowAnyException();
    }

    @Test
    void theDeclaredTypeIsComparedCaseInsensitively() throws Exception {
        assertThatCode(() -> SignatureImageValidator.validate(SignatureImageTestSupport.png(10, 10), "IMAGE/PNG"))
                .doesNotThrowAnyException();
    }

    @Test
    void theLimitsThemselvesAreAllowed() {
        // 4000x3000 = exactly 12,000,000 pixels; 4000 wide and 3000 high are both within the dimension cap
        assertThatCode(() -> SignatureImageValidator.validate(SignatureImageTestSupport.declaredPng(4000, 3000)))
                .doesNotThrowAnyException();
        assertThatCode(() -> SignatureImageValidator.validate(SignatureImageTestSupport.declaredPng(4000, 1)))
                .doesNotThrowAnyException();
    }

    // ------------------------------------------------------------ size limits (read from the header only)

    @Test
    void aPngDeclaring60000By60000IsRejectedWithoutDecodingIt() {
        byte[] bomb = SignatureImageTestSupport.declaredPng(60000, 60000);
        assertThat(bomb.length).isLessThan(100);

        assertThatThrownBy(() -> SignatureImageValidator.validate(bomb, "image/png"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("60000x60000");
    }

    @Test
    void oneDimensionAboveTheCapIsRejected() {
        assertThatThrownBy(() -> SignatureImageValidator.validate(SignatureImageTestSupport.declaredPng(4001, 10)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("dimensions");
        assertThatThrownBy(() -> SignatureImageValidator.validate(SignatureImageTestSupport.declaredPng(10, 4001)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("dimensions");
    }

    @Test
    void totalPixelsAboveTheCapAreRejectedEvenWhenEachSideIsAllowed() {
        // 4000x3001 = 12,004,000 pixels
        assertThatThrownBy(() -> SignatureImageValidator.validate(SignatureImageTestSupport.declaredPng(4000, 3001)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("dimensions");
    }

    @Test
    void aRealImageAboveTheDimensionCapIsRejected() throws Exception {
        byte[] wide = SignatureImageTestSupport.png(4001, 1);

        assertThatThrownBy(() -> SignatureImageValidator.validate(wide)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("4001x1");
    }

    // ------------------------------------------------------------ not an image / wrong type

    @ParameterizedTest
    @ValueSource(strings = { "image/png", "image/jpeg" })
    void textSvgAndHtmlAreRejectedWhateverTheyAreLabelled(String declared) {
        for (String content : new String[] { "just some text, not an image",
                "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"10\" height=\"10\"/>",
                "<html><body><script>alert(1)</script></body></html>" }) {
            byte[] bytes = content.getBytes(StandardCharsets.UTF_8);

            assertThatThrownBy(() -> SignatureImageValidator.validate(bytes, declared))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("PNG or JPEG");
        }
    }

    @Test
    void aPngLabelledAsJpegIsRejected() throws Exception {
        byte[] png = SignatureImageTestSupport.png(10, 10);

        assertThatThrownBy(() -> SignatureImageValidator.validate(png, "image/jpeg"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("does not match");
    }

    @Test
    void aJpegLabelledAsPngIsRejected() throws Exception {
        byte[] jpeg = SignatureImageTestSupport.jpeg(10, 10);

        assertThatThrownBy(() -> SignatureImageValidator.validate(jpeg, "image/png"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("does not match");
    }

    @Test
    void emptyTinyAndNullContentIsRejected() {
        assertThatThrownBy(() -> SignatureImageValidator.validate(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SignatureImageValidator.validate(new byte[0]))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SignatureImageValidator.validate(new byte[] { (byte) 0xFF, (byte) 0xD8, (byte) 0xFF }))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aPngSignatureWithATruncatedBodyIsRejected() {
        byte[] truncated = { (byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 13 };

        assertThatThrownBy(() -> SignatureImageValidator.validate(truncated))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("could not be read");
    }
}
