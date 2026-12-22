## ADDED Requirements

### Requirement: Task answer rendering output reference card

Answers to tasks with `/workspace` references (`Done`) and post-stop (`Cancelled` summary)
SHALL Renders the reference card (photogram row, file drawing card) below the answer text, and replies with the plugin
(`FinishedReply`) Same rendering entrance; no reminder file exists when SHALL takes the file gate to read the dialogue area.

#### Scenario: Task answers with coded quotes
- **WHEN** finally answered with `![Figure](/workspace/%E6%8A%A5%E5%91%8A.png)`
  `[my report.csv](/workspace/my%20report.csv)`
- **THEN** Answer below to render a blue image thumbnail and a file card named `my report.csv`; click on the file card to go through the file
  The gate opens the workspace

#### Scenario: Account after stopping with reference
- **WHEN** The explanation (summary) written after the task is stopped contains `/workspace` Markdown reference
- **THEN** Please render the reference card below as well

### Requirement: Output references are escaped and decoded with percent signs.

`/workspace` link to / image target from the answer, decoded before replaying SHALL by URI percentage sign: legal
`%HH` sequence unsolved by UTF-8; illegal transliteration sequence and text `+`KK3KT is preserved; decoded path is still SHALL by
Cross-border filtering (`..` or Quote Out of Workspace).

#### Scenario: spaces are written as %20
- **WHEN** Model Response `[Report](/workspace/my%20report.csv)`
- **THEN** The reference card displays the file name `my report.csv`, click on the file gate to read in the workspace
  `my report.csv`

#### Scenario: Chinese file names are URL encoded
- **WHEN** Model Response `![Figure](/workspace/%E6%8A%A5%E5%91%8A.png)`
- **THEN** Parsing Quote Paths as `/workspace/Report.png`, render thumbnails by film

#### Scenario: Literal plus signs are not treated as spaces
- **WHEN** The reference target is `/workspace/a+b.png`
- **THEN** The parsed path is still `/workspace/a+b.png`

#### Scenario: Illegal percent sign sequences are left intact
- **WHEN** refers to `/workspace/100%.csv` (`%.c` is not a legal escape)
- **THEN** The parsed path is still `/workspace/100%.csv`, and the reference is not discarded due to decoding failure.

#### Scenario: still subject to out-of-bounds filtering after decoding
- **WHEN** The reference target contains `..` after decoding or points outside the work area
- **THEN** This reference is not rendered as a card
