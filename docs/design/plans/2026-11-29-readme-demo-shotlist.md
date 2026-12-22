#README and promotional material shooting list

Date: 2026-11-29 . Counter-draft: `docs/design/prototypes/readme-draft/README.zh-CN.md` (grey dotted box in preview page, numbering consistent with this text; drafts with one main case per class, alternative case written as " also " )

## Criteria for selecting cases

Each case is composed of at least three: ** (other mobile phone Agent cannot or can't do well), ** understands ** (3 in seconds), ** has a life feeling ** (a week for ordinary people), ** looks good (comparable, moving, and ending with clear results). Hard condition: ** can stabilize **, 10 times more than ten times.

Not: all the houses are playing with shopping cars, flight checks, reading news lists, and watching ads, greeting them in bulk, are easy to describe as wool or illegal.

## Uniform specification (all materials should follow this)

| Item | Request |
|---|---|
| Equipment | Same Anjo. 14+ Cellular (Phone)S4 New interface, light mode |
| Image | The same clean light wallpaper; status bar time, power fixed, signal full, notification empty; system language corresponds to README |
| Account | Special presentation: chat records, orders, contacts are clean, no numbering is required |
| Narrative | Initial line of subtitles for user scripts → Processes (accelerable) |
| Honesty | Accelerating the label "2X" "4X"; cutting off the waiting sign "Cliped" in the corner; not stylishing, not synthesizing the results |
| README | Antogram (GIF or Dynamic WebP, first try WebP, much clearer); First Screen Width 640, ZKK4KT MB; Six-Geet 9:16, ZK7KT, ZKK8KT, ZK9KTTT10KT; Small Action Chart 1:1, 2–3, ZKK14KT KB |
| Social platform | Same material for the MP4 alternative, subtitled |
| Two sets of languages | Chinese version is domestic App, English version is overseas App, consistent with the division of the App case bank (`app/src/main/assets/chat/empty_ideas.json`) |
| Documentation | Put it in a film. `docs/media/`, Named `readme-<Numbering>-<Languages>.<Postfix>`, e.g. `readme-s1-zh.webp` |

## 1. First screen main demonstration

### First screen introduction video (Defined on 2026-11-30, has been put into draft)

- **: The original ** screen appears rough, but only one thing. The first screen is a dynamic design film that you make, and H moves to "operate any App" as an example.
- **How ​​to do**: `docs/design/prototypes/readme-draft/hero/hero.html` is a web animation, `render(t)` draws each frame according to time; use headless Chrome to take screenshots frame by frame (the script is in the session draft area, CDP adjusts `render` and then takes a screenshot), ffmpeg synthesizes mp4, and img2webp compresses it into an animation. The real machine footage is re-edited from the original screen recording, without double-speed markers, and split into frame-by-frame jpg files and placed in `hero/real/` (video in headless Chrome cannot capture new images).
- **Finished film**: Horizontal screen 1280×720, 26 seconds loop; the full version with the title is displayed on the first screen of the README (`docs/media/readme/hero.webp`, 26 seconds, 960 width, 15 fps, 1.7 MB; the version without the title `?nointro=1` starts too abruptly and has been abandoned; the URL must be included when taking frame-by-frame screenshots `?capture=1`, otherwise the automatic playback of the page will cover the screen); `hero/hero.mp4` is the full version with the title (26 seconds, 2.3 MB), which is reserved for Station B and X.
- **Mirror**: "In your phone, the nebula begins." AI "Associate."→ The drawings are written in the English version.01 Say, "Three milk teas near Bibi, make a table."→ 02 You're always on your cell phone, searching the shop, checking the house on the back of the green box. → 03 The result forms are back to conversation and ask if they should be placed.→ Real-time video "Wearing, Operation" App"and the chart of the accounts, it's all a matter of words."W1A1F1 3 parallel sets)→ "As for the power ring," I'll give it to you. ULTRON-PRO"Eightth → The end sign and label.
- **Constraints**: No third-party brands appear in the picture (takeaway apps, store names, and prices are all fictitious and generic); only draw what it can really do.

### H while painting and doing it

- ** says, "No more screens." This is a unique image of ULTRON-PRO that no one else can take.
- ** image **: The main screen is full of videos (or red books) and people are watching; "Play a single takeout from the last house" to the ULTRON-PRO capsule; a small live image of ULTRON-PRO appears in the corner, opening the takeout from App, choosing it, stopping it before the payment; the video is not stopped; and finally pops up "Do it, as you confirm the payment".
- **Preparation**: Meituan Waimai has been logged in and has a historical order and delivery address; inquiry mode (will stop before payment).
- **Specifications**: Horizontal screen 16:9 synthesis (the phone is centered and both sides are left blank for subtitles), or vertical screen original painting; 12–15 seconds, process 4×.
- **English version**: Uber Eats focuses on the last order.
- **Drafts taken and put in**takes/h31.1 Seconds, the work. 16×;violation 3602.6 MBMP4 Kwang 540B Station-screen video is full screen, and a little capsule "typist" is on the screen.→ New Dialogue →"The American group ordered a copy of the last takeout from the house." 2.5 "Again: Next order."¥30.9The store has been coded; the person who was before the delivery was cut off. 20 Seconds. Real time small images in the capsule panel, not in the corner. Front desk is. B We're gonna have to go to the Chinese National Geographic video and the screen

## Two and eight categories of capabilities, one main case for each category

README does not just say "operate App". The action is divided into eight categories, each of which is a single case, with an animation and an alternative. The motion picture is heavy, and each section is contained within the 1.5 MB.

| Category | Numbering | Main case (User original) | Focus of the video | To log in, /, prepare |
|---|---|---|---|---|
| Operation App | A1 | ~~, "Call some tea, play a song, check the delivery" and do ~~ at the same time | No more. The draft is changed to A2 | — |
| | A2 | The list of coffee shops reading the book, the capsules "Query this screen" "to evaluate the collections of the first three houses in the public domain." | Bring up the current screen and cross the App | The popular comment is already in the log. The draft "Operations any App" (takes/a1, 34.4 second, work on the 20x): Little Red Book Searches the list of hot coffee shops on the top of the Shenzhen Coffee Explorer, about 2 minutes, 50 seconds, three collections completed, and the end of the article shows how the branch and the same name store are chosen. Change the capsule without default digital assistants; cut off two sets of people's time in the open |
| | A3 | "Put together what the group talked about today." | We'll take it from the chat room | Weclid (old material available, available for replication or re-shoot) |
| Internet access | W1 | "Online compares the sale price of iPhone 17 Pro with the sale price of 17 Pro with the screen, and send me a table." | Backstage browser to page, poach, tab in the dialogue | Web page is not posted. The video is taken (takes/w1, 22.7 seconds, approximately 3 minutes, 40 seconds completed, waiting for 12-40x) and is confirmed. The camera is: roll-out of the task card, small image zooms of the web page, and a slide table is shown in the second column. The original "three sweeps robots over price and margin" 8 is only completed with 2/5 and discarded with 2/5 |
| | W2 | "Look at me, the new issue this week, pick out the bug sequence." | Use your website | Login in to ULTRON-PRO 'browser' (optional B station "see later") |
| File and calculation | F1 | "Look where the money went last month. Draw a picture." | Sandbox run, Python, back to the drawings and conclusions | Presentation bill CSV (demonstration data, image indicated). taken (takes/f1, 17 seconds, waiting area 30x), pending confirmation. Front desk reply not to display chart questions fixed (DeskExchange supplementation /workspace Quoted, read by subtask area of reporting source) |
| | F2 | "Find out the photo of the bill from the photo album this month and synthesize it with a PDF to send me." | Read albums, sandbox synthesis, file cards | Album Pictures/UltronProDemo has been placed with a 4 presentation box (printing "Demonstration data" non-realware". Filmed (takes/f2, 17.7 seconds, approximately 70 seconds completed, waiting area 16x), confirmed that the draft and F1 column "Documents and calculations" were added to #971 and no more to the chart; end-point card is turned over 4 page PDF. Two previous attempts (unable import tool, no point in the chart 6 minutes) were abandoned |
| Generate | G1 | Send a picture of the "background to the sea." | Original graphs → new graphs | Picture model (OpenAI or Gemini) |
| | G2 | "and this photo is a video of the 5 seconds." | Move the picture | Video model (volcanic ark Seedance) |
| Telephone and voice | V1 | The courier called, ULTRON-PRO to get you a summary + micro-mail follow-up draft | ♪ Live subtitles once and for all ♪ | Real-time voice service (OpenAI Realtime or soybag); friends dialing with another cell phone; verify #870 |
| | V2 | Call Master Wang and ask him what time we can fix the air conditioner tomorrow | ULTRON-PRO Allocation, Dialogue, Hang-up, Reward | Idem; number with friend |
| | V3 | Walking and ULTRON-PRO voice caller | For the promotional, README | Ibid |
| Cellular Data | D1 | "Tomorrow afternoon, we'll change to 4, text the participants." | No, App, done in a few seconds; I'll ask you before texting | All authorized by one key; demonstration meeting and contact number with another card or friend |
| | D2 | "What kind of App I'm using most this week?" | Read time, row in seconds | All authorized by one key |
| Automation | T1 | "Search, Kyouta, pay money, sign it all, and then every day, 8 point will do it." | Check each item, poach, a timed assignment | - Scavengers (logged in), Kyoto, paid for; only sign up for ads and no ads |
| | T2 | "This drop is above the 50 block." | Conditional task card + Preview next time | - The treasure hunt |
| Call it anytime | R1 | People are outside, sending "Look at GitHub, ULTRON-PRO, what's star, cut me off." | We've got text and intercepts on the side of Wei-shin | Settings › Wessy. Scanning bound; avoiding typing in micro-mails (#749. The draft has been taken and put in.takes/r127.5 sec, waiting place 36×/22×"and then replace it with a non-logged-in " GitHub Go, go, go! wangzan101/ULTRON-PRO How much is this warehouse now? star"I'm on the screen." 2 Minute back text and screenshot, end of the screenshot. Bug: "Rear-based web pages are running" capsules blocking the right side of the line for response and magnifying the screenshot; screenshot is desktop page, file list is still loaded |
| | R2 | The phone is the only one that's on the computer | Left terminal, right cell phone | Get the computer installed. ULTRON-PRO It's... Skill or CLICell phone. USB Connected. taken and put in draft.takes/r233 sec, screen 1080pWaiting for the place 3–4×Claude The desktop says, "Let's put it on the phone." ULTRON-PRO Check the car house for the month. SUV "The top three sales, companions/ultronpro It's... CLI Peddle; cell phone opens the sidebar "backscreen" › See the image, zoom in, and then click the right and left screens. The main screen only is a static front page, so it's taken a re-show for the first time |

The following are some of the most important examples of the video footage of the event: W1, F1, F2, D2, L1, L2, R2.

## 3. Small animated pictures

| Numbering | Image | Ready | Status |
|---|---|---|---|
| L1 | Light a guy with a screen opening. AppThe ad was jumped. | Setup to open the "Auto Skip Open Advertisement" | Bus house: ads are on the way. 0.4 The second was jumped. ULTRON-PRO Jump, to be confirmed. Disappears: information flow thumbnails are not suitable and open advertising is unstable |
| L2 | I got a hard message, a little capsule, "Question this screen," "How does this come back," and two or three suggestions for a response | Suspended capsules; model with visuals | The last two times, ULTRON-PRO used the grey sending button (named "unable") as a cell phone, and it was not texted and fixed |
| L3 | ULTRON-PRO, show me | Choose a simple three- or four-step process | The first demonstration is going back to the desktop, the desktop weather component is out of the area and has been cut. The skills are wrongly written "Scroll multiple times in the demonstration" and are not rolled |
| L4 | "I'll have less ice for coffee." One more memory page | None | The draft has been filmed and put in (takes/l4, 16.7 seconds). The first receptionist returned "Recorded" but did not exist and was repaired (Preamble: Remember that class requests must be sent on a mission) |

Specification: 1:1 or vertical screen, 2-3 streen, original speed or 2x.

## 4. Other materials

| Materials | Where do you use it? | Annotations |
|---|---|---|
| ** repository sharing card ** (Social preview) | The image that was displayed when the link was posted to X, Twitter, the group | 1280×640The warehouse.**It's not set yet.**It's on the... GitHub Automatically generated. Use the nebula image to add the slogan "In your phone." AI "Associate." The lowest cost, the most exposed, the first.`readme-draft/social-card.png`(Source file) social-card.htmlNo head. Chrome Press 1280×640 Export. The nebula press App Redraw the first page, using a generic icon with eight types of capabilities, without leaving any other home App icons;to repository Settings › Social preview Upload |
| E "Call it anywhere" diagram | A poster, a little red book | Cell phones are in the middle, talking pages, capsules, power keys, micro-intelligence books, telephones, computers, six portals, using the nebula style; and in SVG, one version in the dark and one in the light |
| 30-60 Second promotional film | X, B station, video number | You can add a long screen to the Introduction to the hero.html. Original plan: nebula opening → H brushing → V1 answer → W1 page tab → G1 repainting → R1 micro-credential → end sign and download address |
| Graphics for 9 diagrams | Little Red Book | One cover (Groons + slogans), each other: large title + cell phone screenshot |

## 5. Sequence

1. Share cards and diagrams: no, do first.
2. The first without log-in is W1, F1, F2, D2, L1, L2, R2.
3. App and website backshows: H, A1, A2, T1, T2, W2, R1.
4. Friends to work with or with models: V1, V2, D1, G1, G2.
5. All Chinese versions are completed and reproduced in English.
6. Replace the place in the draft with the material and land README.

### Screenshots instead of screen recordings (Defined on 2026-11-30, already put into draft)

Generate pictures, take calls, automate three cells without recording videos, and use a real machine screen (full screen, frameless, equal size to other cells, 540 width webp, in `takes/`):

- **G1 Generate Pictures**：`g1a`Say, "For the weekend book club..." and it's a question-and-answer place.+ `g1b`(posters, attachments) PNG and A4 PDFThe test machine does not have a drawing model, so use the poster as an example; "Background to Seaside" is moved to "Could say."
- **V1 making and receiving calls**: `v1a` (receiving page: automatic answering standby, rules, opening remarks) + `v1b` (dial page: filling in the number and things to be done). The record page has a real number, but it is useless; the call record is not intercepted when expanded.
- **T1 Automation**：`t1`"Every morning 8 I'll take a look. GitHub Go, go, go! ULTRON-PRO New. issue…」→ Timed Tasks per Day 08:00 Run. Sign to the sentence and insert "and can say"; "Online" by Gerry. issue The example is replaced by an evaluation of the headphones.

### Typesetting adjustment (2026-11-30)

- Capacity is divided into two classes: operation App, access to the Internet, file and calculation of retention lines (conformity of the figure) 150 The video is a two-graph line; it is a four-card line that is created, connected to telephone calls, cell phone data, automated, and then a four-card card (one map each).180 And they're "also" synthesized into a list.
- `w1` `f1` `f2` `d2` The four animations cut off the empty home page at the beginning, starting from the frame when the message bubble appears (from 2.0 / 6.0 / 2.5 / 3.5 seconds respectively, 10 fps heavy pressing).
- "Why is ULTRON-PRO" moved to the front screen video and changed to a row of five.
- Two demonstrations, "Call it anywhere" by height width (deepscreen 180, screen 700), leave only those that are not present in the following table: suspension capsules, long power keys, telephones.
- The second half: If the mobile phone requires you to leave a sentence, the detailed table will be folded; the structural diagram will be folded. The full page dropped from about 9100 pixels to about 7000.

### Scope of entering the warehouse (2026-11-30)

- The materials actually used in the draft and README are included in main: `README.zh-CN.md`, webp, `hero/hero.webp`, `hero/hero.mp4`, `hero/hero.html`, and sharing cards used in `takes/`. The pictures and links in the draft are changed to the directory where the draft is located. You can directly open the draft on GitHub to see the effect.
- Not in the warehouse: `hero/real/` (real machine footage and frame-by-frame jpg, more than 60 MB), original screen recording, old placeholder svg, local preview page. To re-render the first screen clip, first re-export `hero/real/` from the original screen recording according to the editing parameters above.
- The official replacement of the Chinese README should be changed together with the English `README.md` and the translations in each language: `ReadmeTranslationsTest` requires that the number of `##` sections and local images in the translation be consistent with the English version.

### Official replacement (2026-11-30)

- The draft has been implemented: `docs/readme/README.zh-CN.md` has been replaced with a new version, the English `README.md` has been rewritten according to the same structure and pictures, and the six translations of Traditional Chinese, Japanese, Korean, Spanish, Turkish and Vietnamese have been rewritten accordingly. Draft `README.zh-CN.md` deleted.
- The materials used in README are moved from the draft directory to `docs/media/readme/` and renamed according to content (such as `app-capsule-order.webp`, `files-bill-chart.webp`). `takes/` and `hero/hero.webp` are no longer left in the draft.
- The first screen is changed back to the full version with the title (2026-11-30). The first screen of the English version is still a movie with a Chinese interface; in the future, the English first screen movie will replace `hero.webp`. The old gif and new README in `docs/media/` are no longer referenced.

### The ability area is changed to 3×3 grid (2026-11-30)

- The original left picture and right text line: The main text of the GitHub desktop version is 838 pixels wide, and the 38% left column is only about 318. Two 150-wide pictures cannot fit. They are stacked vertically into a long strip. Three lines are about 2000 pixels high, and the right column is another wall of text.
- Change to a 3x3 Tug: 9 image is all 220 width; class headings are shown in cross-list headers (operating App, file and calculation in two rows); each cell is shown only a chart, a sentence, a line description. The original rows of the "speakable" and subwords describe a list of groups below the composite chart. The entire section is down from about 2700 to about 2350 pixels.
- In the future, when changing this section, first render and check according to the width of 838 pixels (`gh api markdown` is rendered with github-markdown-css, and the text width is set to 838).
