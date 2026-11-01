package com.almanara.edms.common.web;

import java.util.List;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

import com.almanara.edms.common.dto.ApiError;
import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.common.exception.ConflictException;
import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.exception.InvalidFilterException;
import com.almanara.edms.common.exception.InvalidStateTransitionException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.exception.TooManyRequestsException;
import com.almanara.edms.common.exception.UniqueIndexViolations;
import com.almanara.edms.document.engine.exception.DocumentGenerationException;
import com.almanara.edms.document.engine.exception.DocumentNotFoundException;
import com.almanara.edms.document.engine.exception.PermanentFailureException;
import com.almanara.edms.document.template.dto.TemplateValidationResult;
import com.almanara.edms.document.template.exception.TemplateValidationException;

import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    // ---------- Existing Handlers ----------
    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ApiError> handleNotFound(ResourceNotFoundException ex, HttpServletRequest req) {
        log.warn("Resource not found: {}", ex.getMessage());
        return build(HttpStatus.NOT_FOUND, ex.getMessage(), req);
    }

    @ExceptionHandler(DuplicateResourceException.class)
    public ResponseEntity<ApiError> handleDuplicate(DuplicateResourceException ex, HttpServletRequest req) {
        log.warn("Duplicate resource: {}", ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), req);
    }

    @ExceptionHandler(InvalidFilterException.class)
    public ResponseEntity<ApiError> handleInvalidFilter(InvalidFilterException ex, HttpServletRequest req) {
        log.warn("Invalid filter: {}", ex.getMessage());
        return build(HttpStatus.BAD_REQUEST, ex.getMessage(), req);
    }

    @ExceptionHandler(InvalidStateTransitionException.class)
    public ResponseEntity<ApiError> handleInvalidStateTransition(InvalidStateTransitionException ex,
            HttpServletRequest req) {
        log.warn("Invalid state transition: {}", ex.getMessage());
        return build(HttpStatus.BAD_REQUEST, ex.getMessage(), req);
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ApiError> handleAccessDenied(AccessDeniedException ex, HttpServletRequest req) {
        log.warn("Access denied: {}", ex.getMessage());
        return build(HttpStatus.FORBIDDEN, "You do not have permission to perform this action", req);
    }

    /**
     * Bad credentials, disabled and locked accounts all look the same to the caller (no account-state oracle);
     * the real reason is only logged.
     */
    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<ApiError> handleAuthentication(AuthenticationException ex, HttpServletRequest req) {
        log.warn("Authentication failed ({}): {}", ex.getClass().getSimpleName(), ex.getMessage());
        return build(HttpStatus.UNAUTHORIZED, "Invalid username or password", req);
    }

    /**
     * Without this, the catch-all below turns every deliberate ResponseStatusException
     * (401 refresh, 403/409 register, ...) into a 500.
     */
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ApiError> handleResponseStatus(ResponseStatusException ex, HttpServletRequest req) {
        HttpStatusCode code = ex.getStatusCode();
        HttpStatus status = HttpStatus.resolve(code.value());
        String phrase = status != null ? status.getReasonPhrase() : "Error";
        String message = ex.getReason() != null ? ex.getReason() : phrase;
        log.warn("Request failed with {}: {}", code.value(), message);
        return error(code)
                .body(ApiError.of(code.value(), phrase, message, req.getRequestURI()));
    }

    @ExceptionHandler(TooManyRequestsException.class)
    public ResponseEntity<ApiError> handleTooManyRequests(TooManyRequestsException ex, HttpServletRequest req) {
        log.warn("Rate limited on {}: retry after {}s", req.getRequestURI(), ex.getRetryAfterSeconds());
        return error(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(ex.getRetryAfterSeconds()))
                .body(ApiError.of(HttpStatus.TOO_MANY_REQUESTS.value(), HttpStatus.TOO_MANY_REQUESTS.getReasonPhrase(),
                        ex.getMessage(), req.getRequestURI()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiError> handleValidation(MethodArgumentNotValidException ex, HttpServletRequest req) {
        List<String> details = ex.getBindingResult().getFieldErrors().stream()
                .map(fe -> fe.getField() + ": " + fe.getDefaultMessage())
                .toList();
        log.warn("Validation failed: {}", details);
        return error(HttpStatus.BAD_REQUEST)
                .body(ApiError.of(400, "VALIDATION_ERROR", "Request validation failed", req.getRequestURI(), details));
    }

    /** Malformed JSON or a value that doesn't fit the field (e.g. an unknown enum constant). */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiError> handleUnreadable(HttpMessageNotReadableException ex, HttpServletRequest req) {
        log.warn("Unreadable request body: {}", ex.getMostSpecificCause().getMessage());
        return build(HttpStatus.BAD_REQUEST, "Malformed request body or invalid field value", req);
    }

    /** A request parameter or path variable that cannot be converted (e.g. a non-numeric number). The value is not echoed. */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiError> handleTypeMismatch(MethodArgumentTypeMismatchException ex, HttpServletRequest req) {
        log.warn("Invalid value for request parameter '{}'", ex.getName());
        return build(HttpStatus.BAD_REQUEST, "Invalid value for parameter '" + ex.getName() + "'", req);
    }

    /** The servlet multipart limit rejected the upload before the controller ran. */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiError> handleUploadTooLarge(MaxUploadSizeExceededException ex, HttpServletRequest req) {
        log.warn("Upload rejected, size limit exceeded: {}", ex.getMessage());
        // CONTENT_TOO_LARGE is the RFC 9110 name of 413; the reason stays "Payload Too Large" so the body is unchanged
        return error(HttpStatus.CONTENT_TOO_LARGE).body(ApiError.of(HttpStatus.CONTENT_TOO_LARGE.value(),
                "Payload Too Large", "Uploaded file exceeds the maximum allowed size", req.getRequestURI()));
    }

    /** A message written for the client (BR-008). It is returned as is, so it must carry no internal detail. */
    @ExceptionHandler(BadRequestException.class)
    public ResponseEntity<ApiError> handleBadRequest(BadRequestException ex, HttpServletRequest req) {
        log.warn("Bad request: {}", ex.getMessage());
        return build(HttpStatus.BAD_REQUEST, ex.getMessage(), req);
    }

    /** A message written for the client (BR-008). It is returned as is, so it must carry no internal detail. */
    @ExceptionHandler(ConflictException.class)
    public ResponseEntity<ApiError> handleConflict(ConflictException ex, HttpServletRequest req) {
        log.warn("Conflict: {}", ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), req);
    }

    /**
     * A plain IllegalArgumentException comes from a library (for example Enum.valueOf) or from code not yet moved to
     * {@link BadRequestException}; its message may name internals, so the client gets a generic one (BR-008). The
     * full message is logged.
     */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiError> handleIllegalArgument(IllegalArgumentException ex, HttpServletRequest req) {
        log.warn("Illegal argument: {}", ex.getMessage());
        return build(HttpStatus.BAD_REQUEST, "Invalid request", req);
    }

    /** Same rule as {@link #handleIllegalArgument}: generic for the client, the full message is logged (BR-008). */
    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<ApiError> handleIllegalState(IllegalStateException ex, HttpServletRequest req) {
        log.warn("Illegal state: {}", ex.getMessage());
        return build(HttpStatus.CONFLICT, "The request conflicts with the current state of the resource", req);
    }

    // ---------- NEW: Document Generation Specific ----------
    @ExceptionHandler(DocumentNotFoundException.class)
    public ResponseEntity<ApiError> handleDocumentNotFound(DocumentNotFoundException ex, HttpServletRequest req) {
        log.warn("Document not found: {}", ex.getMessage());
        return build(HttpStatus.NOT_FOUND, ex.getMessage(), req);
    }

    @ExceptionHandler(DocumentGenerationException.class)
    public ResponseEntity<ApiError> handleDocumentGeneration(DocumentGenerationException ex, HttpServletRequest req) {
        log.warn("Document generation error: {}", ex.getMessage());
        // Return 400 Bad Request – business rule violation
        return build(HttpStatus.BAD_REQUEST, ex.getMessage(), req);
    }

    @ExceptionHandler(PermanentFailureException.class)
    public ResponseEntity<ApiError> handlePermanentFailure(PermanentFailureException ex, HttpServletRequest req) {
        log.error("Permanent failure during document generation: {}", ex.getMessage(), ex);
        // Return 409 Conflict – operation cannot be retried or is permanently invalid
        return build(HttpStatus.CONFLICT, ex.getMessage(), req);
    }

    @ExceptionHandler(TemplateValidationException.class)
    public ResponseEntity<TemplateValidationResult> handleTemplateValidation(TemplateValidationException ex) {
        return error(HttpStatus.UNPROCESSABLE_CONTENT).body(ex.getResult());
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiError> handleDataIntegrity(DataIntegrityViolationException ex, HttpServletRequest req) {
        log.warn("Data integrity violation: {}", ex.getMostSpecificCause().getMessage());
        // BR-039: a lost race, or a write path without a pre-check, on the partial unique e-mail indexes is a conflict
        if (UniqueIndexViolations.violatesAnyOf(ex, UniqueIndexViolations.PARTNER_EMAIL_INDEXES)) {
            return build(HttpStatus.CONFLICT, "Email already exists", req);
        }
        // Spec 015: the same lost race for a document number or a DASHED numbering code
        if (UniqueIndexViolations.violatesAnyOf(ex, UniqueIndexViolations.DOCUMENT_NUMBER_INDEXES)) {
            return build(HttpStatus.CONFLICT, "Document number already exists", req);
        }
        if (UniqueIndexViolations.violatesAnyOf(ex, UniqueIndexViolations.NUMBERING_CODE_INDEXES)) {
            return build(HttpStatus.CONFLICT, "Another DASHED numbering configuration already uses this code", req);
        }
        return build(HttpStatus.BAD_REQUEST, "Data integrity constraint violated", req);
    }

    /**
     * E2E-F1: Spring MVC's own client errors (unknown route, unsupported method or media type, missing parameter or
     * part) keep their status instead of falling into the 500 below. Client-supplied values are not echoed; the
     * {@code Allow} / {@code Accept} headers the framework computed are kept. A 406 gets the JSON body too: see
     * {@link #error}.
     */
    @ExceptionHandler({ NoHandlerFoundException.class, NoResourceFoundException.class,
            HttpRequestMethodNotSupportedException.class, HttpMediaTypeNotSupportedException.class,
            HttpMediaTypeNotAcceptableException.class, MissingServletRequestPartException.class,
            ServletRequestBindingException.class, HandlerMethodValidationException.class })
    public ResponseEntity<ApiError> handleFrameworkClientError(Exception ex, HttpServletRequest req) {
        ErrorResponse framework = (ErrorResponse) ex;
        HttpStatusCode code = framework.getStatusCode();
        if (code.is5xxServerError()) {
            log.error("Request mapping error", ex);
        } else {
            log.warn("Request rejected with {} ({})", code.value(), ex.getClass().getSimpleName());
        }
        String message = switch (ex) {
            case NoHandlerFoundException e -> "No endpoint matches the request";
            case NoResourceFoundException e -> "No endpoint matches the request";
            case HttpRequestMethodNotSupportedException e -> "HTTP method not supported for this endpoint";
            case HttpMediaTypeNotSupportedException e -> "Content type not supported for this endpoint";
            case MissingServletRequestParameterException e -> "Required parameter '" + e.getParameterName() + "' is missing";
            case MissingServletRequestPartException e -> "Required part '" + e.getRequestPartName() + "' is missing";
            default -> {
                HttpStatus status = HttpStatus.resolve(code.value());
                yield status != null ? status.getReasonPhrase() : "Invalid request";
            }
        };
        HttpStatus status = HttpStatus.resolve(code.value());
        return error(code).headers(framework.getHeaders())
                .body(ApiError.of(code.value(), status != null ? status.getReasonPhrase() : "Error", message,
                        req.getRequestURI()));
    }

    // ---------- Generic Fallback ----------
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> handleGeneric(Exception ex, HttpServletRequest req) {
        if (StorageLogSafety.identifiesStorage(ex)) {
            // the message or stack trace may name a storage key or path
            log.error("Unexpected error occurred ({})", StorageLogSafety.classChain(ex));
        } else {
            log.error("Unexpected error occurred", ex);
        }
        return build(HttpStatus.INTERNAL_SERVER_ERROR, "Unexpected error occurred", req);
    }

    private ResponseEntity<ApiError> build(HttpStatus status, String message, HttpServletRequest req) {
        return error(status)
                .body(ApiError.of(status.value(), status.getReasonPhrase(), message, req.getRequestURI()));
    }

    /**
     * Error bodies are always JSON. A preset content type skips {@code Accept} negotiation; without it a client that
     * accepts only, say, XML gets no 4xx at all: the body cannot be written, the original exception reaches the
     * container, and its error page answers 500.
     */
    private static ResponseEntity.BodyBuilder error(HttpStatusCode status) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON);
    }
}