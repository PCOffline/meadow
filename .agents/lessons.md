# Lessons for coding agents

Each rule comes from a real mistake in this repository. [AGENTS.md](../AGENTS.md) has the rules
for commits, branches, pull requests and tests. This file adds what those rules don't say.

## Add a lesson

Add a lesson as soon as you find a mistake that you made or a bug. Add it on the branch of your
task, in a `docs(agents)` commit of its own, so that the lesson ships with the pull request.

Look back again when each pull request of your session merges:

1. Read the review comments, the red CI runs, the commits after the first push and what the
   person corrected.
2. Find each mistake that no rule here prevents yet.
3. Add a lesson for each one, on a new branch from the latest `main`, in a `docs(agents)` pull
   request.

When you find no new mistake, open no pull request.

Write the rule that prevents the mistake in each task, not the story of this one:

- Pass the test: the rule changes what an agent does in a task about another feature. A rule
  for one feature goes in a code comment next to that code.
- State the target behaviour: "Scroll to each node before you click it." Add the reason in one
  short sentence when it isn't clear.
- Prefer a check to a lesson. When a test, a lint rule or a CI step can catch the mistake, add
  that check.
- Keep each rule in one place. Search this file, AGENTS.md and CONTRIBUTING.md first. When a rule
  exists, make its words sharper.
- Write what an agent can't find by looking: the trap, the reason, the unwritten convention.
  Leave API facts, command options and values to the docs, `--help` and the files that hold them.
- Name the file that holds a value that can change, not the value.
- Put the rule under the heading where an agent looks for it.
- Remove or merge each rule that your change makes old.
- Follow **Writing** in AGENTS.md.

## Plan the work

- Ask when a word in the request has two meanings and each meaning changes different code.
- Push as soon as the code and its tests are written, and open the pull request. CI builds the
  app and runs the tests and stories. Read its results and fix from them. Compile nothing
  locally: no Gradle, no Android SDK, no Maven. Maven Central refuses these sessions (429).
- Report each bug that you find, also when you don't fix it on this branch. Name the file and
  what a person sees.

## Code

- `data` and `usage` import nothing from `ui`. Put a value that both sides need in `data`.
- With no local build, copy the `@OptIn` and the imports from a file that already uses the API.
  For example, `ModalBottomSheet` needs `@file:OptIn(ExperimentalMaterial3Api::class)`.
- When you change the signature of a function, search all of `app/src` for its callers. Tests in
  other files call it too, and one missed caller stops the whole test job from compiling.
- Change the screen at once, before the server answers. `awaitWrite` can wait for seconds (`WRITE_TIMEOUT_MS`).
  When the write fails, show the failure and put back what the person entered.
- Use `ActionState.run` for an action that runs once. It drops a call while it is busy, and the
  same call for a short time after a success (`SETTLE_MS`). Start an action that people repeat quickly in
  `AppGraph.scope`.
- Listen with `MetadataChanges.INCLUDE` when the code reads `isFromCache`. By default, Firestore
  sends nothing when the server only confirms the cache, so code that waits for the server hangs.
  To test this, turn the network off, start the listener, then turn the network on.
- Firestore keeps the order of writes that start on the same thread. Start them with
  `Dispatchers.Main.immediate`, with no suspension before the write.
- A stored field lives in many places: the model, the reader, each write path, the security
  rules and their tests, the Cloud Functions, the editor, and each integration test in
  `backend/integration-tests` that compares a whole stored shape. Find and change each one.
  - A `set` with no merge deletes each field that it leaves out.
  - The Cloud Functions write with `merge: true`, so they keep each field that they don't name.
- Store "no choice" as null, so that an editor that nobody touched has nothing to save.
- Keep a callback that a gesture or an effect reads later by identity, as `rememberLatest` in
  `ui/limits/WeekGrid.kt` does. `rememberUpdatedState` compares with `equals`, and two references
  to the same local function (`::drawn`) are equal whatever they capture. So it keeps the first
  one, with the values of the first composition.
  The content of a small wrapper composable skips for the same reason. Read what the reference gives
  outside the wrapper, and use the values inside.
- Clear a request flag after the work that it starts. A `LaunchedEffect` keyed on the flag
  restarts when the flag changes, and that cancels the work.
- When a screen says when something opens or ends, check each other rule that applies at that time.
  The end of one limit opens an app only when no other limit rests it then. Test such a rule
  with random mixes of all limits against a plain step-by-step walk, as `OpeningTimesTest.kt` does.
- Give an item in a lazy list a different key in each place where it can show. The list follows
  its first visible item by key, so an item that moves takes the list with it.
- Midnight splits a break, a cap and a request. When you read time from the day before, go back as
  far as the longest setting reaches, and test a case that starts the day before.
- Handle the cases that real phones and logs produce. Before you add a guard or a test for an
  edge case, find a device, a log or an Android source that produces it.
- Put a zero-width space (`\u200B`) after the en dash of a range that can wrap. Android doesn't
  break a line there, and splits "3:00 AM" inside "AM" when the range is too wide.

## Tests

- See each new test fail on CI. Push a branch with only the fix undone, and open a draft pull
  request from it into your branch. Read its test job, then close it. Ask the person to delete
  that branch: a cloud session can't delete branches.
- When you change the words of a control or a title, search `app/src/test` and `app/src/androidTest`
  for its string id. Each test that finds the control by its words breaks.
- Give a list of numbers that you compare one type. Kotlin types `listOf(15, 0L)` as a list of
  `Long`, so it never equals a list that holds an `Int`, though both print the same.
- Run each test class of the screen that you change, as well as your new tests.
- Find a text field again by its node's `id` after you type into it. A matcher on its
  placeholder text stops matching: the typed text takes the placeholder's place.
- Make each test pass whatever ran before it in the same JVM. An earlier `EmulatorTest` can set
  up Firebase. Put state that a test sets in `AppGraph.store` back in a `finally` block.
- Use one context for each store in a test. `AppGraph.store` is made once for the whole test JVM,
  so it can hold an earlier test's `Application`. A `LocalStore(app)` made next to it reads other
  preferences, and doesn't see what `AppGraph.store` wrote.
- Give each test app its own package name. The app catalog and the usage log keep their data for
  the whole test run.
- Look at a new layout or animation before you push. In a scratch Robolectric test, add
  `@GraphicsMode(GraphicsMode.Mode.NATIVE)`, set `mainClock.autoAdvance = false`, step frames with
  `advanceTimeByFrame()`, and save `captureToImage()` as a PNG. A dialog is a window of its own:
  capture `onNode(isDialog())`, not the root.
- Remove dead code before you test it. Make the real function `internal` and call it from the
  test, so that production code has no hooks for tests.
- For a heuristic, such as a colour match or a ranking, write tests with real cases first. Then
  tune the heuristic until they pass.
- Test a screen that reads several sources with each one arriving on its own, in the order that a
  phone loads them. A test that gives all the data at once misses a list that opens in the wrong place.
- Test an editor with several edits in a row, of different kinds, and check all of its state after
  each one. When a callback keeps the state of the first composition, only the first edit works.
- Test each branch of the code that you add before the first push, also the edge cases that no
  screen shows. CI fails a run under the coverage floors (`.github/scripts/coverage_floor.py` for
  the app, `test:integration` in `backend/package.json` for the Cloud Functions), and each fix
  costs a full run.
- Delete `app/build/test-results` before you read the failures of a filtered run. Old results
  stay there.
- Test offline paths with `backend.db.disableNetwork()`. Turn the network on again in a
  `finally` block.
- Before the next tap, wait until the screen shows each change on the backend, and shows that the
  action that made it ended (its message, or its button on again). A Cloud Function writes before
  it answers, so the data can arrive while the action still runs, and `ActionState.run` drops each
  tap until it ends. The lost tap shows only as a wait that runs out.

- The end-to-end tests run a debug build with the network on. Background work, such as the
  daily update check, finds real data there. Keep anything that opens over a screen by itself
  out of debug builds, or the tests tap and count the wrong window.

### Robolectric screen tests

- A plain `ScreenTest` has no Firebase, so each backend action fails. Assert the error note.
- To test content at a set width, put it in `showScrolling`. `show` stretches its content to the
  whole screen, and ignores a smaller `Modifier.width`.
- Open dialogs in a test class with no `qualifiers` in its `@Config`. With a tall phone,
  Robolectric never settles while a dialog is open, and the test hangs.
- A gallery state that opens a dialog with a text field takes `defaultScreen = true`. The
  gallery tests draw it on Robolectric's default screen, where it settles; on their tall phone
  it hangs. A dialog with no text field, such as the keypad, settles on both.
- Check accessibility on the narrow default screen too. A tall phone can hide a small touch
  target.
- A click on a node outside the visible part of a scrolling column does nothing, and the test
  doesn't say so. Scroll to each node in a scrolling column before you click it. Click a node
  with no scrolling parent, such as a button fixed under the column, without a scroll:
  `performScrollTo` fails on it. Content that you add to a column, or a taller component, moves
  the controls under it: run the screen's tests, stories and journeys again.
- `assertAccessible` fails a screen with no heading. A card that a test shows alone has none of
  its own: give the card's title `semantics { heading() }`, as each card in the app has.
- Click with `performSemanticsAction(SemanticsActions.OnClick)` when `performClick()` does
  nothing, for example on a dialog's button.
- Find a node by its whole content description, or by the start of it with a `SemanticsMatcher`.
  A matcher with `substring = true` also finds each other node whose description holds the same
  words, such as a summary that names each change, and the test then fails with two nodes.

### End-to-end tests

- After a save, the editor closes and a note shows at the bottom of the screen for a while
  (`toast` in `ui/UiSupport.kt`). It takes each tap on what is under it. Call
  `waitForSnackbarToGo` before the next tap.
- Tap with `tapAtRest` where the screen can still move: in a sheet after typing, and in a list
  that news from the backend changes. Compose's idle waits for neither the keyboard nor the
  backend, and a tap on something that moves is lost.
- The app's delays run on the test's clock (`compose.mainClock`), not on real time.
  `compose.waitUntil` moves that clock only one frame per check, so on a slow emulator a 10 s
  delay can outlast a 15 s wait. In a wait for something that a delay ends, move the clock in
  step with real time, as `waitUntilBackend` in `EndToEndTest.kt` does.

### Stories and pictures

- The Pictures emulator has no Firebase and none of the apps that the demo data names. Replace
  each default parameter that reaches `AppGraph` or a repository. Set app state in
  `AppGraph.store`, and put it back at the end of the story.
- A pull request draws only the stories that it adds or changes. When you change a screen, run
  through the stories that use it too: `main` draws all of them, and fails there.
- Name no clock time in a story caption. The Pictures emulator says times in its own clock style
  (6:00 PM), so a caption that says 18:00 doesn't match its picture.
- Give each time to come in story data from `System.currentTimeMillis()`. Screens count it from
  the real clock and say it from the story's clock (`LocalNow`, set to `Device.now`).
- Give demo data that shows an age ("4 min. ago") a time before `DemoGarden.now`. The gallery pictures
  count ages to that moment, so that they don't grow while the pictures are drawn.
- Look at the pictures when the workflow is done. They are on the `pictures/pr-<number>` branch.
  Look at the "before" ones too. A blank picture, or one without its image, is a bug in the picture
  tests: make them wait for what is missing (the `waitFor` functions in `Device.kt`). Compose can be
  idle before the emulator shows its last frame.

## CI and pull requests

- Push in batches. Each push cancels the CI run before it.
- Run each CI linter locally, at the version that `.github/requirements.txt` or the lock file of
  `backend/` pins. Install `shellcheck` first (`pip install shellcheck-py`): without it, actionlint
  skips the scripts in the workflows and passes. Run Biome in `backend/` too: the functions' own
  lint is oxlint.
- Read a failed job with `get_job_logs` and `return_content`. The proxy blocks the log download
  URL. Search the log for `FAILED`, `error` and `✖` (a failed end-to-end test): its tail is the
  clean-up. A long log comes back as a file of JSON: read its `logs_content` with Python and
  search its lines.
- Find the failed tests of a job by `failed test(s):`, which `failed_tests.py` writes at the end.
  The logcat that an end-to-end job prints keeps only its last lines, so it often misses the
  failed journey. The proxy blocks the download of the job's reports.
- A test that waits on the emulators (`EmulatorTest`) can time out on CI in one run and pass in
  the next. Re-run the failed job once, after the whole run ends: GitHub refuses a re-run while
  other jobs of the run go on. When it fails again, find the cause. Look for the same failure in
  `main`'s latest run of the job first: when `main` has it, say so in the pull request.
- The `integration` job also fails when the integration tests take less than 90% of the functions'
  branches. A new branch in `backend/functions/src` needs an integration test, not only a unit
  test. The coverage table at the end of the log lists the lines that no test runs.
- The integration tests run in a cloud session: install `openjdk-25-jre-headless` with `apt`, set
  `JAVA_HOME` to it, then run `npm run test:integration` in `backend/`.
- A stacked pull request: when its base is squash-merged, merge `main` into it. Compare the old
  base with `main` (`git diff <old base> origin/main`). For each file that `main` changed only
  through the base, take your branch's side of each conflict. Then set the base to `main`.
  Then compare the merge with your branch's old head (`git diff <old head> -- app/src`): it shows
  only what `main` added. Git can merge a squashed block in a second time, with no conflict.
- After each merge in a stack, check each pull request above it at once. Deleting a base branch
  closes the pull requests on it. To reopen one, push its old base branch again, reopen it, and
  set its base to `main`.
- Warm caches saves no Gradle cache when one with the same key exists. The key comes from the Gradle
  build files. When you change what that workflow downloads, change a Gradle build file too.
- A job on `main` that sets up Gradle saves the Gradle cache unless it has `cache-read-only: true`.
  The first job to save wins. Build once saved a cache without the unit tests' libraries before
  Warm caches could, and pull requests then failed with 429 from Maven Central.
- CodeQL runs only on pull requests to `main`, and a ruleset needs its results before a merge.
  A new base doesn't start it. When you set a pull request's base to `main`, push to it after
  that: merge `main` into it when `main` has moved.
- Post a release note comment only when `problems(parse_note(text))` in
  `.github/scripts/release_notes.py` is empty. It returns a list and exits with 0, so a `&&`
  after it posts a bad note too. To fix a posted note, edit that comment.
- Deliver reads only the pull requests whose commits are on `main`. When a stacked pull request
  merges into its base branch, cover its change in the release note of the pull request that
  brings it to `main`, and name it in `Replaces`.
- Keep the `<!-- pictures: start ... -->` and `<!-- pictures: end -->` lines when you change a
  pull request description. The Pictures workflow writes between them.
- Write no Pictures markers of your own in a new description. The workflow finds its exact start
  line (`START` in `.github/scripts/pr_pictures.py`) and the first end line. Another pair makes it
  add a second Pictures section on each run.
- When a change stores new data, compare it with `legal/privacy_notice.md`. Say in the pull
  request what the notice says about it.
- Before you build on a GitHub feature, check that this repository can use it. A personal
  account owns this repository. Thus it can't use a merge queue, which needs an organization. Read
  the feature's page in `github/docs` on `raw.githubusercontent.com`: `docs.github.com` doesn't
  resolve here. You can't see the repository's settings, so ask for a screenshot instead of
  writing click paths from memory.
- A ruleset that targets "All branches" also guards each pull request branch. With "Require
  status checks to pass", GitHub then refuses each push to a branch that exists.
- The rulesets of `main` refuse a commit without passing checks, so a workflow can't push to
  `main`. Publish what a workflow makes on a branch of its own, as `pictures/readme`. Look at the
  runs of a workflow on `main` after a ruleset changes: nothing else shows that they fail.

## Cloud Functions

- Make each document reference before the reads of a `Promise.all` start. A reference with a broken
  id throws at once. Inside the array, the reads before it go on alone, and their failure stops the
  whole function.

## Cloud sessions

- Send labels in a JSON file (`gh api --input`) when you create an issue. In a shell loop, a
  label with a space splits, and GitHub creates the broken labels.
