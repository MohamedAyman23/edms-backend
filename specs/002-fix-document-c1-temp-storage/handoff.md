# Handoff: C1 — arbitrary storage object read/copy/delete via template mapper

**Status**: implemented and tested; **uncommitted and unstaged**.

## Root cause

`TemplateMappingService.createFromMapping` used the client-supplied `TemplateMappingRequest.fileId` as a raw R2
storage key. It downloaded that object, copied it to `templates/originals/...`, used it as the template, and then
deleted it. Nothing checked the prefix, the format or who uploaded it, so any `TEMPLATE_CREATE` holder could read,
copy and delete any object in the bucket (for example generated documents).

## Fix

- Temp files are stored under `templates/_tmp-analysis/<user-segment>/<uuid><ext>`.
  - `<user-segment>` is derived from the authenticated user (hash of the username), never from request data.
  - `<ext>` is whitelisted: `.xlsx`, `.xlsm`, `.xltx`, `.xltm` (Excel, from the client file name, default `.xlsx`)
    or `.docx` (Word). The client file name never reaches the key.
  - The key is written with `uploadFileWithKey`, so the stored key equals the returned `fileId`.
- `createFromMapping` validates `fileId` before any storage operation (`requireOwnTempKey`): exact pattern match for
  the current user, otherwise `IllegalArgumentException` (wrong prefix, `..`, another user's segment, bad extension,
  malformed UUID, extra segments, null). No authenticated user means `AccessDeniedException`.
- Download, original copy and cleanup all use the validated key. The temp file is deleted only after the template
  version was saved; a failed mapping leaves it in place.

## Tests

`TemplateMappingTempFileTest`: 28 passed, 0 failed, 0 skipped (focused run only).

Covers arbitrary/generated/signature keys, traversal, bad extensions and malformed keys (zero storage calls),
another user's key, unauthenticated calls, the valid flow (exact key deleted after the uploads), a failed mapping
(no delete), odd client file names, and Word uploads.

## Files involved

- `src/main/java/com/almanara/edms/document/template/service/TemplateMappingService.java`
- `src/test/java/com/almanara/edms/document/template/service/TemplateMappingTempFileTest.java` (new)

## Important: do not commit unrelated changes

`TemplateMappingService.java` also contains **pre-existing, unrelated** uncommitted changes that must not go into
the C1 commit:

- the `document.*` virtual-namespace validation in `validateTableField`;
- a formatting-only reflow of `default -> { ... }` in the signature-anchor switch.

Stage only the C1 hunks of that file (imports, the temp-file constants, the `createFromMapping` temp-key lines,
and the `storeTempFile` / `tempExcelExtensionOf` / `requireOwnTempKey` / `currentUserSegment` methods), or
separate the unrelated hunks first.

## Not done / out of scope

Cleanup of abandoned temp files (no expiry job exists), and the other findings of the Document module review.
