# Feature Specification: Excel signature images sized to their target cells

**Feature Branch**: `feature/integration-hardening` (no dedicated branch)

**Created**: 2026-10-06

**Status**: Approved

**Input**: Manual E2E of the Packing List Excel template with signature `E2E Test Signature`: the signature image
was inserted but did not match its target cells.

## Problem

`SignatureStamper.stampExcel` anchored the picture to a fixed box of 3 columns × 4 rows starting at the
`{{signature}}` cell, with no offsets. The box was a cell count, not a measurement: it ignored the actual column
widths, row heights and merged regions, and Excel/LibreOffice stretched the image to fill it, so its aspect ratio was
lost. On the Packing List template (label `G19:K19`, token `G20`) the box covered only `G20:I23` (about half the
signature block's width) and overlapped the text in `G22`.

## Requirements

- **R1 Target box (merged)**: when the `{{signature}}` cell lies inside a merged region, that merged region is the
  signature target box. A template author configures the signature area by merging cells.
- **R2 Target box (fallback)**: otherwise the target box is the existing default: 3 columns × 4 rows starting at the
  token cell.
- **R3 Measured size**: the target box size is measured from the sheet's actual column widths and row heights; rows
  that do not exist or have no explicit height use the sheet's default row height.
- **R4 Fit**: the image is scaled by `min(boxWidth / imageWidth, boxHeight / imageHeight)`, using the image's header
  dimensions, so its aspect ratio is preserved and it fits completely inside the target box.
- **R5 Centre**: the scaled image is centred horizontally and vertically in the target box (via anchor offsets).
- **R6 No overflow**: the image never extends beyond the target box.
- **R7 Unchanged behaviour**: a workbook without the token is returned unchanged; every token is cleared and replaced
  by the image; Word signature sizing stays at its fixed 140 × 50 pt.
- **R8 No contract changes**: no API, database or schema changes.

## Out of scope

- Word signature sizing.
- Changing existing templates. The Packing List template should later merge an explicit signature area under the
  label (for example `G20:K21`) so the signature does not overlap the `G22` content; until then it uses the R2
  fallback box.

## Acceptance Criteria

1. A wide image in a merged target is width-limited: it spans the box width, its height is smaller than the box
   height, and its aspect ratio is preserved.
2. A tall image in a merged target is height-limited, with its aspect ratio preserved.
3. The image is centred in the merged target (equal margins on the non-limiting axis).
4. The image never exceeds the merged target.
5. Without a merged region, the 3 × 4 fallback box is the target and the aspect ratio is preserved.
6. A workbook without the token is returned unchanged.
7. The token is cleared and replaced by exactly one picture per token.

Covered by `SignatureStamperExcelSizingTest`.
