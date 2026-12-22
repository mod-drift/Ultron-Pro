# Forensics: The output quote percent sign escape is not decoded + the main answer does not render the card

## 2026-11-20 AM (local + real machine Mate X2, HarmonyOS 4.2 / API 31)

### A. Empirical library behavior (root cause of defect 2)

`commonmark-0.30.1-destinations.txt`: The same version of the project commonmark-java 0.30.1 runs straight ahead, and the project is not going to be able to get any more than the original version of the project
destination returns `my%20file.csv` in its original form in Chinese
The same thing with `%E6%8A%A5%E5%91%8A.png` -- the decryptor does not decode, and the application layer does not decode with the real file name.

### B. Real machine inspection (defect found 1)

Load main（c4ef434c + Decoding fixation)→ connect-computer Commit Task Generate /workspace/my report.csv
(with spaces) with /workspace/Report.png(Chinese) Reaction Markdown Quote delivery, link target by URL Rule
%1 coded' Job completed. Answers include `![…](/workspace/%E6%8A%A5%E5%91%8A.png)` and
`[my report.csv](/workspace/my%20report.csv)`。

- **01-before-main-answer-no-cards.png**: There is only inline text below the answer, **without any cards/thumbnails**——
  `OutputRefs` is only answered by plug-in (FinishedReply), but the main answer is not answered by ExchangeStatus.Done.
  (This figure is attached to the construction of a code-reconstructed device only, which is used to characterize the missing connection

### C. Real machine retest (wiring + decoding fully repaired version)

Rerun the same task (refurbishment branch with StatusCard connection):

- **02-fixed-cards-rendered.png**: Turquoise thumbnails and file cards appear below the answer.
- Pixel scan: Cyan RGB(0,150,136) bounding box 644×400px, aspect ratio 1.61 = 64×40 ✓
  (The decoded path is read by the file gate, unbelonged).
- **03-fixed-filecard-decoded-name.png**: The file card name displays `my report.csv`
  (CSV type badge + file name, non-`my%20report.csv`).
- **04-fixed-open-csv-viewer.png**: Click the file card → The App view page opens, with the title `my report.csv`,
  The content of `name,score / Alice,90` is correct (openSent → relative → file gate is fully connected).
- **05-fixed-open-photo-viewer.png**: Click the picture card → open the large picture viewing page (the entire green picture is displayed).

### D. Single test

- `MarkdownModelTest` +3, `WorkspaceRefTest` +2 (decoding shape/bare form/literal + and illegal escape/encoding out of bounds
  Dropping / photo categories) and directing and full `:app:testDebugUnitTest`, `:core:test` are passed.
