package com.almanara.edms.common.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.NoSuchFileException;

import org.junit.jupiter.api.Test;

import com.almanara.edms.file.exception.StorageObjectNotFoundException;

/** F6: an exception chain that may name a storage key or path is recognised, and described by class names only. */
class StorageLogSafetyTest {

    private static final String SECRET = "secret-KEY-123";

    @Test
    void aMarkedExceptionIsRecognisedAtAnyDepth() {
        StorageObjectNotFoundException marked = new StorageObjectNotFoundException("generated/" + SECRET, null);

        assertThat(StorageLogSafety.identifiesStorage(marked)).isTrue();
        assertThat(StorageLogSafety.identifiesStorage(new RuntimeException("outer", marked))).isTrue();
        assertThat(StorageLogSafety.identifiesStorage(
                new RuntimeException("a", new IllegalStateException("b", marked)))).isTrue();
    }

    @Test
    void aFileSystemExceptionInTheChainIsRecognised() {
        Throwable chain = new RuntimeException("wrap", new NoSuchFileException("/data/" + SECRET + "/x.pdf"));

        assertThat(StorageLogSafety.identifiesStorage(chain)).isTrue();
    }

    @Test
    void aPlainChainAndNullAreNotStorageIdentifying() {
        assertThat(StorageLogSafety.identifiesStorage(new RuntimeException("x", new IllegalStateException("y"))))
                .isFalse();
        assertThat(StorageLogSafety.identifiesStorage(null)).isFalse();
    }

    @Test
    void aCauseCycleTerminates() {
        RuntimeException a = new RuntimeException("a");
        RuntimeException b = new RuntimeException("b", a);
        a.initCause(b);

        assertThat(StorageLogSafety.identifiesStorage(a)).isFalse();
        assertThat(StorageLogSafety.classChain(a)).isEqualTo("RuntimeException <- RuntimeException");
    }

    @Test
    void theClassChainHasClassNamesOnlyAndNoMessage() {
        Throwable chain = new RuntimeException("wrapper " + SECRET,
                new StorageObjectNotFoundException("generated/" + SECRET + "/doc.pdf",
                        new NoSuchFileException("/data/" + SECRET + "/x.pdf")));

        String text = StorageLogSafety.classChain(chain);

        assertThat(text).isEqualTo("RuntimeException <- StorageObjectNotFoundException <- NoSuchFileException");
        assertThat(text).doesNotContain(SECRET);
        assertThat(StorageLogSafety.classChain(null)).isEmpty();
    }
}
