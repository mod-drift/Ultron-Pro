# Five PR scope integration acceptance records

Date: 2026-11-25
Range: `integration/pr-batch-2026-11-25`, design is `docs/design/specs/2026-11-25-pr-integration-design.md`.
Conclusion: Acceptance and acceptance is approved within limits.

## Scope and Commit

This time only #826, #297, #306, #827 and #830. Users have stopped the remaining 14 PRs, which are not realized and are not within the scope of this acceptance.

Designs to be submitted to `dc8319c62` and `2af96c9f4`. The functionality after the base is submitted as follows:

| PR | Functional Submission | Acceptance and inspection coverage |
|---|---|---|
| #826 | `195f956fe` | Title and stop summary language |
| #297 | `ba97697ec` | Secure HTML Session Export and Preview |
| #306 | `71841c351` | Save master model overlay and non-variable running snapshots from dialogue |
| #827 | `7ecb80646` | Multiline card operation display |
| #830 | `9b5c17022` | Recent Task ExcludeSync |

Each function retains the signature of the contributor to an atom and the required contribution; #297 retains the signature of the two contributors.

## Complete CI

The following checks were actually performed and adopted on the final submission series:

- core: 4414 tests, 0 failures, 0 errors, 5 skipped.
- app: 3824 tests, 0 failures, 0 errors, 0 skips.
- Debug APK build and androidTest compilation passed.
- CLI: 90 Python tests, and contract/integration checks passed.
- relay: Go and Kotlin integration test passed.
- Translation Tool: 12 tests passed.
- Resource check: A total of 4396 resources in 13 interface languages passed.
- Logging tool: 7 tests passed.

## Real machine acceptance

Practically perform all 63 orientation functionality tests on a selected Android 14 tester, resulting in 63 passage, 0 failure, 0 skip, over:

- HTML export preview.
- Model selection tab.
- Real TaskRun execution.
- Multi-line operation, card and capsule interface.
- Exclusion of recent tasks.

## Review conclusion

The independent review of each mandate was adopted;#306 and #830 The recovery rounds are reviewed in a limited range. The first design document end-of-line spaces found in the end of the branch review were removed and the differences checked. #306 Important Issues - coverage of the dialogue NoModel Identification, sharing of drafts to save selection binding, first Desk Send a retest after the rejection, and the dialogue reference configuration Provider Ownership - all realized fail-first Return and rehabilitation, targeted review confirmed four complete settlements without addition Critical/Important Return. The above-mentioned production restoration has been reversed. #306 The single atom is submitted, and the final complete code tree is the same as the one at the clean review.

The share capsule TextLink medium-impact area is slightly greater than the footer, and the item is the accepted MINOR conclusion, which is not modified during this cycle.

## Validate boundaries

This record does not claim to have completed the acceptance of the real model service provider, nor does it state that the full App test package for instrumentation is running. The existing AGP/compileSdk and Kotlin warnings are still unblocked and problematic.
