# Plan: record the office screens in the front-end system design

## Brief Description

All office screens are now drawn in Stitch. Update the front-end system design with their routes and dialogs, and the backend work the screens showed to be missing. Documentation only.

## Implementation Strategy

Edit `docs/system-design/front-end-system-design.md`: the office route table in section 6, the operation matrix in section 7 and the phase table in section 13. Check each new claim against the resource classes.

## Impacted Services

No code changes. The document adds future work for user-service and payment-service.

## Architecture Justification

Long forms are pages so they can be linked to and survive a refresh. Short actions on a record are dialogs so the record stays in view.

## Risk Assessment

- Mockups contain sample values. The document states that code enums and the matrix win.
- The two new endpoints are proposals; the tickets settle their shape.

## Execution Checklist

- [x] Check the endpoints the new screens need
- [x] Update routes and dialogs
- [x] Update the operation matrix and phases
- [x] Run the document checks
