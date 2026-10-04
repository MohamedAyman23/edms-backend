package com.almanara.edms.document.engine.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;

import com.almanara.edms.common.outbox.service.OutboxMessagePublisher;
import com.almanara.edms.document.engine.service.DocumentEngineService;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.document.selection.DocumentDataAccess;
import com.almanara.edms.document.selection.DocumentSelectionService;
import com.almanara.edms.document.signature.service.SignatureService;

/** H3: the temporary GET /test-generate/{docId} debug endpoint must stay removed. */
class DocumentGenerationControllerRoutingTest {

    private final DocumentEngineService engine = mock(DocumentEngineService.class);
    private final GeneratedDocumentService documents = mock(GeneratedDocumentService.class);
    private final DocumentGenerationController controller = new DocumentGenerationController(documents,
            mock(DocumentSelectionService.class), mock(OutboxMessagePublisher.class),
            mock(ApplicationEventPublisher.class), engine, mock(SignatureService.class),
            mock(DocumentDataAccess.class));
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(controller).build();

    @Test
    void testGenerateIsNotExposedAndNeverInvokesTheEngine() throws Exception {
        String path = "/api/v1/documents/test-generate/" + UUID.randomUUID();

        int getStatus = mvc.perform(get(path)).andReturn().getResponse().getStatus();
        int postStatus = mvc.perform(post(path)).andReturn().getResponse().getStatus();

        assertThat(getStatus).isIn(404, 405);
        assertThat(postStatus).isIn(404, 405);
        verifyNoInteractions(engine, documents);
    }

    @Test
    void controllerExposesNoGetHandlersAtAll() {
        assertThat(Arrays.stream(DocumentGenerationController.class.getDeclaredMethods())
                .filter(m -> hasGetMapping(m)).toList()).isEmpty();
        assertThat(Arrays.stream(DocumentGenerationController.class.getDeclaredMethods())
                .map(Method::getName)).doesNotContain("testGenerate");
    }

    private static boolean hasGetMapping(Method method) {
        return method.isAnnotationPresent(GetMapping.class);
    }
}
