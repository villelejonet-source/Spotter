# Changelog

What changed for people using Spotter, newest first. Every pull request that changes something a
user or the website would notice adds a line under **Unreleased**; `/release` turns that section
into the new version's entry and writes the store notes from it. Versions are the Android
`versionName` (`versionCode` in brackets); the full build record is the version table in
`docs/play-store/README.md`.

## Unreleased

### Added
- A new program, Strength: upper and lower days where bench, overhead press, squat and deadlift
  change from week to week. A ramp (like 50 × 8, 55 × 6, 60 × 3), sets of 5, a heavy week and a
  light week, then around again with more weight. Do extra reps on the heaviest set of the ramp and
  the weights go up sooner. The website shows it and can edit it too.

### Changed
- Your numbers follow you between programs. A new program, or a plan rebuilt from the questionnaire,
  starts every lift from what you've logged, whatever program it was for. Before, 5/3/1 only looked
  at recent bench, squat and deadlift records. When a lift moves to a new rep range, its first weight
  is worked out from what you did in the old one.

### Fixed
- "Make it easier" never makes the next sets heavier than the ones you just did, and keeps a weight
  you picked yourself instead of clearing it.
- A lift you finished before making the rest of the workout easier now counts as progress.
- Repeating a workout or adding an exercise no longer starts from the weights of an easier day.
- Swapping an exercise that has warm-up sets gives the right weights, and swapping between a hold and
  a lift done for reps no longer turns seconds into reps.
- 5/3/1: skipping the all-out set repeats the week instead of moving on to heavier weights. "Replace
  in plan" gives the new lift its own training max, and swapping back brings the week's sets back.
- If the online backup ever loses workouts, the app notices on its next sync and sends them again.
- The first time you do a lift the plan has no weight for, the weight you type on one set now
  fills in on the sets after it. Before, you had to type it on every set. A warm-up's weight stays
  on the warm-up.
- A lift you do on two days with different sets and reps (a heavy and a light day) now progresses
  on each. Before, each day was judged by the other day's targets, so it could stand still or drop.
- Going up in weight for fewer reps, as the plan asks, no longer counts as a stall or a drop. It
  could suggest a lighter week or changes to a lift that was going well, and show a minus under
  "Main lifts". Bodyweight exercises at the top of their reps no longer count as stalled either.
- A workout logged while restoring a backup was interrupted is kept and backed up. Before, it was
  deleted when the restore carried on.

### Website
- Today, History and Levels are quick to open right after your first backup. With many workouts
  they could take minutes or fail for a moment.
- Signing out of the website no longer signs you out of the app, which stopped its backup.
- Changing your password no longer says "Password saved" when it is still waiting for the code
  we emailed you.
- Levels: this week's quests on Today and on the Levels page, lift mastery on the Levels page,
  and your year in review (Today links to it from December 1 to January 15).
- Profile has a "Show levels and badges" switch, the same one as in the app; turned off, the
  website hides levels too.
- Today appears sooner after the site has been idle: the page no longer waits for your whole
  plan before showing, and the sign-in check runs next to the database.
- Plans: a 5/3/1 plan is called 5/3/1 in the plan list, not Custom.
- Levels and badges: your level is on Today, and Progress has a Levels tab with how XP is
  earned and every badge, the same as in the app.
- Workout history shows how you felt before and after each workout and its effort. Lighter
  sessions are marked "Lighter session" (was "Lighter week").
- Progress pages leave lighter sessions and low days out of the charts and the change column,
  and tag them in an exercise's session list. Insights has a "How training felt" card.
- The plan editor can set any lift to 5/3/1, with its training max and current week. Today's
  next workout shows a 5/3/1 lift's week, workouts mark the AMRAP set, and the export includes it.
- Saving the profile on the website no longer undoes a body weight you just logged on the same
  page (or a change synced from the phone): fields you didn't touch take the newest values.
- The website's data export lists each workout's exercises in the order you did them, keeps
  exercises with no sets logged, includes each exercise's notes, superset, rest and swap, and
  now also exports your planned (scheduled) workouts. The CSV gains an exercise number and keeps
  each exercise's sets together.
- On the website:
  - a starting weight with a decimal comma ("62,5") in the plan editor is kept instead of
    silently cleared;
  - "Plan weeks ahead" no longer puts a workout on a day you've already trained;
  - workouts started just after midnight on the oldest Monday of a chart or the calendar are
    no longer left out;
  - a long week streak shows as "11+" on a Monday before your first workout of the week,
    instead of "11";
  - deleting your latest body weight moves your profile weight back to the entry before it;
  - being sent to the login page, or away from it, no longer risks signing you out.
- New timed holds in the plan editor progress like every other exercise (a few seconds longer
  each time) instead of defaulting to "None". "RIR autoregulation" is now labelled "Double
  progression (RIR)", which is what it does.
- The website fits phones better: editing a plan no longer scrolls sideways (each exercise's
  fields stack under its name), the calendar shows dots in the month and lists the month's
  workouts below it, text fields no longer make iPhones zoom in, buttons, chips and links are
  easier to tap, lists and tables use more of the screen's width, and the bars stay clear of
  the iPhone's home indicator.
- The website switches between pages faster: a page you've just visited opens instantly instead
  of loading again, Today and Insights fetch all their cards at once, every section shows its
  outline the moment you tap it, and scrolling on phones is smoother.
- The website has a new look: dark-first with a glowing orange accent, monospace numbers, a new
  sidebar, and a "Jump to…" command palette (⌘K) to reach any page or action. Light mode
  follows your system setting.
- The website's Today page is a dashboard: stat tiles with trend lines and the change in volume
  against the previous four weeks, a weekly volume chart with a 4W/12W/6M/1Y switch, your next
  workout with this week's progress as a ring, a training heatmap, records and recent workouts.
- The website's charts match: progress lines and body weight glow over a fading area, bar charts
  fade with the latest bar highlighted, and muscle balance shows its target range as a dashed band.

### iOS (not released yet)
- The whole app runs on iOS from the same shared code as Android (#13–#20).
- Fixed a crash on iOS whenever the app logged a warning, such as a failed sync (#27).
- Builds without cloud backup no longer show account buttons that couldn't work (#21).
- The app has its icon on iOS too (it showed a blank placeholder).

## 1.6.0 (14) — 2026-12-29

### Added
- Choose what's easier today: "Make it easier" at the check-in, on any day, and in the menu of a
  workout from your plan. Pick weight and sets, only weight, only sets or only reps, and see what
  it does to one of your lifts before you decide. During a workout the sets you've ticked stay, the
  rest are filled in again, and "Keep as planned" brings the plan back. It's still a lighter
  session, so it won't count against your progress.

### Changed
- A lighter session no longer cuts sets, weight and reps all at once. "Weight and sets" leaves the
  reps as planned, and a 5/3/1 lift does this week's sets made easier, without the last all-out
  set, instead of the deload week's. A whole lighter week works as before.
- Moving around the app is smoother: pages glide in from the side and back out again, a workout
  slides up over the page you were on and down when you close it, tabs fade in, and the bottom
  bar slides away instead of vanishing. If your phone is set to reduce or remove animations,
  pages switch instantly.

## 1.5.0 (13) — 2026-11-15

### Added
- Save workouts to Health Connect (Android): turn it on in Profile and each workout you finish
  is added to Health Connect with its time and estimated calories, so Fitbit and other health
  apps count it. Deleting a workout removes it there too. If Spotter hasn't been allowed, Profile says
  where to allow it.
- Recovery on Today (Android): turn on "Use sleep and recovery" in Profile and Spotter reads
  last night's sleep, heart rate variability and resting heart rate from Health Connect. Today
  shows how recovered you look and why, and the check-in before a workout suggests keeping
  it as planned, going lighter or resting. You can always answer for yourself instead. What
  it reads is never stored or sent anywhere.

## 1.4.0 (12) — 2026-11-08

### Added
- Suggestions on Progress now wait until a plan has had time to work (6 weeks and 12
  sessions), then focus on lifts that have stalled: exercises that help that lift (incline
  press and triceps work for a stalled bench, all on the lift's own day), a variation, a new
  rep range or another set, ordered for your goal, with what you've already tried last. Pick
  any, or "Not now" for four weeks. Progress also shows how each main lift moved over the last
  four weeks. No more "train chest twice a week" on a lower-body day. A lighter week after
  low check-ins still comes early.
- Weekly quests: three small goals every Monday ("Train 3 times", "Set a PR", "Try an exercise
  you've never done"), 50 XP each, on Today and on Levels and badges. They start with this
  update's week, so earlier weeks don't change your level.
- Lift mastery: bronze, silver and gold for squat, bench press, deadlift and overhead press,
  from your best estimated 1RM against your body weight (on Levels and badges; gives no XP).
- Your year in review: from December 1 to January 15, Today has a card with your workouts,
  time, volume, PRs, strongest month, favourite exercise and the badges you unlocked.
- Share a level-up, a new badge or your year in review as an image, from the workout summary
  and the year in review.
- The "Levels and badges" switch in Settings now syncs: turning it off hides levels on your
  other phones and the website too.

### Also in this release (from 1.3.0, which was never uploaded)
- Everything under 1.3.0 below.

## 1.3.0 (11) — 2026-11-02

### Added
- Programs: the plan screen says what kind of plan you're on, and "Change program" shows a card
  for each way to train (Full body, Upper / Lower, Push / Pull / Legs and 5/3/1) with who it's
  for, what a week looks like and how it progresses. The ones that suit your answers are marked.
  Pick one to see the plan it would give you, then switch without redoing the questionnaire;
  starting weights come from your recent bench, squat and deadlift, and your history is kept.
  The last step of the questionnaire uses the same cards, and 5/3/1 now says it needs a barbell
  instead of hiding.
- Levels and badges: every workout earns XP (finishing it, its working sets, any PRs, a
  check-in, and reaching your days a week), and XP levels you up from Fresh Chalk to Mythical
  Beast. 23 badges to unlock, from First Rep and Piano Mover to Comeback Kid and Night Owl.
  The summary after a workout shows the XP it earned, the level bar filling up and any new
  badges; Today and Progress show your level, and Progress opens every badge. Your workouts so
  far count straight away. A lighter session earns as much as any other, and missing a day
  never costs anything. Settings can hide it all.
- Check in before a workout: "Start workout" asks how you feel today (five faces, or Skip). On a
  low day (1 or 2) it offers to make just today a lighter session: fewer sets at about 90% of
  the weight, shown as "Lighter session" in the workout. A lighter session never counts against
  your progress, and it doesn't start a deload week.
- Rate a finished workout: the summary asks "How did it go?" and, if you like, how hard it was
  (effort 1–10).
- Progress takes how you felt into account:
  - a workout you kept as planned on a low day (a check-in or rating of 1–2) never counts as a
    miss, so a bad day doesn't hold back or lower your next weights; it still counts if you hit
    your reps;
  - low days and lighter sessions are left out of plateau checks and lift trends, and of the
    exercise charts, where the log tags them "Low day" or "Lighter session";
  - feeling low before or after 3 workouts in 10 days suggests a lighter week;
  - a single lighter day no longer resets the "lighter week every 6 weeks" suggestion.
- The Progress tab has a "How training felt" card: your average check-in and rating over the
  last 4 weeks, and how many were low days.
- 5/3/1: pick "5/3/1" when building a plan (with a barbell) for Wendler's four days: press,
  deadlift, bench and squat, each followed by assistance work. Each main lift runs on a training
  max (90% of your estimated 1RM):
  - weeks 1–3 are 5s, 3s and 5/3/1 at set percentages, the last set as many reps as you can;
    week 4 is a deload;
  - the workout card shows the week and training max, and what the last set asks for;
  - after week 4 the training max goes up (+2.5 kg upper body, +5 kg lower); falling short on
    the last set lowers it to 90% and repeats the week;
  - a lighter session on a low day does the deload loads without using up the week.

### Also in this release (from 1.2.1, which was never uploaded)
- Every fix listed under 1.2.1 below.

## 1.2.1 (10) — 2026-11-01

### Fixed
- Restoring your backup on a new or reinstalled phone no longer leaves out workouts done on a
  plan, or a plan day, that you later deleted on the website. They come back as workouts that
  are no longer linked to that plan.
- With Spotter on two phones, applying a suggestion ("add a set", a new rep range, a variation,
  an extra exercise) now changes the right exercise in your plan on either phone. The two
  phones also stop replacing each other's suggestion cards and no longer show the same card
  twice.
- An exercise set to "None" progression on the website now keeps last session's weight and
  reps, instead of adding weight like double progression. It's no longer flagged as stalled
  either, so it doesn't bring plateau suggestions or a deload.
- Skipping setup on first launch no longer leaves an empty screen without the bottom bar; it
  opens Today.
- A set ticked with 0 reps, or with the reps left blank, no longer counts as a lift: it isn't
  the best set, doesn't give a 1RM or a record, doesn't block later records, and doesn't raise
  the next workout's weight. The website's exercise progress skips it too.
- A change made at the very moment a sync started could be left out of the backup until it was
  edited again. Now it goes with the next sync.
- Weighted holds (a plank with a plate, for example) no longer get estimated 1RM or volume
  records, since their reps are seconds. A longer hold at the same weight is still a record.
- Adding weight to a bodyweight exercise (pull-ups, dips) no longer looks like a drop in
  strength: it doesn't count as a plateau, can't trigger a deload, and the plan review doesn't
  show the lift as weaker.
- Today keeps up with the date when the app stays open overnight: this week's workouts, the
  streak, the heatmap and today's planned workout move on to the new day instead of staying on
  the day the app was opened.
- An exercise added on the website that your app doesn't know yet (the website gets new
  exercises before the app update does) now shows up on the phone once the app is updated,
  instead of never. The first sync after updating fetches the backup again to pick it up.
- Restoring a large backup while another phone or the website saves changes no longer misses
  a record now and then.
- Starting a plan day, or repeating a past workout, while another workout is in progress now
  asks first ("A workout is in progress") with a button to go to it, instead of silently opening
  the running workout.
- New plans give main lifts on linear progression a first weight that fits the reps they ask
  for, instead of one a few percent too heavy.
- Warm-ups and weight rounding never go below the empty bar: 10 kg for an EZ bar, 25 kg for a
  trap bar.
- Weights like 1.005 now round up to 1.01 when shown.
- Logging body weight again for the same day no longer leaves the earlier entry behind in the
  backup.
- Tapping Finish twice no longer records the workout's personal records twice.
- If restoring a backup stops partway (the connection drops), the next sync carries on with the
  restore instead of asking whether to use the backup or merge.
- During a workout:
  - typing an effort outside the scale (RPE 11, or the "1" on the way to typing 10) no longer
    clears the effort already saved;
  - a set can be ticked straight after typing its reps;
  - "copy previous" closes the keypad, so it no longer shows the old typed value;
  - the swap sheet never shows the previous exercise's alternatives;
  - a save that fails while typing shows "Couldn't save" instead of closing the app.
- Quick double taps no longer close two screens (for example Done on the workout summary, or
  Add in the exercise picker, which could also add the exercises twice) or open the same
  workout twice.
- If saving your plan at the end of setup fails, Start works again so you can retry, instead of
  staying greyed out.

## 1.2.0 (9) — 2026-10-31

### Added
- A warm-up panel at the top of every workout: tap it for 5–6 mobility drills picked for what
  you're training (shoulder work on upper-body days, hips and ankles on leg days), and tick them
  off as you go.
- A plan review on Today every four weeks or so when a main lift has stalled (sooner if two
  stall together). It shows how each main lift has moved and suggests exercises for the muscles
  around a stalled one (for a stuck bench: incline press, close-grip bench, shoulder press) or a
  variation to swap in. Pick what you want and apply it, keep your plan, or come back later.
- Delete a finished workout, in the app (History → the workout → the bin icon) or on the website
  (the workout's page → Delete workout). Its sets and any records set in it go too, on every
  device; a scheduled day it completed shows as not done again.

### Changed
- "Add warm-up set" adds one set at a time, stepping up towards your working weight, and stays
  until you finish your first working set, so you can add as many as you like.
- The app takes on the website's look: Spotter's own colours (a near-black dark mode with the
  orange accent, and a matching light mode), the Geist fonts with monospace numbers, outlined
  cards, a glowing main button and a new tab bar. Android's wallpaper colours (Material You) are
  now off by default; turn them on in Profile → Appearance. Anyone who already chose keeps their
  choice.
- The app's Today tab is a dashboard: your next workout with this week's progress as a ring,
  stat tiles with trend lines (this week against your goal, volume over four weeks with the change
  against the four before, week streak, all-time workouts) and a heatmap of training days. Start
  workout now sits at the bottom of the screen, in reach of your thumb.
- Logging a workout is easier on the eyes and thumbs: taller set rows and fields, weights and reps
  in monospace digits, finished sets tinted with a glowing tick, and a short vibration when you
  tick or untick a set. The rest timer shows big digits under a glowing progress line, with larger
  −15 s, +15 s and Skip buttons.
- Progress and History match the new look: charts draw a glowing line over a fading area with
  monospace axis labels, muscle balance shows the target range as a band on each bar (and no longer
  breaks long names like "Shoulders" with large text), records and workout stats use monospace
  numbers, and the History calendar marks today with a ring.
- Profile, onboarding, the plan and the account screens finish the new look: settings grouped in
  outlined cards, choices highlighted in the accent, the next plan day outlined in orange, and
  rounded text fields.

### Fixed
- Switching between the bottom tabs is instant. It used to fade for most of a second, so the
  previous tab showed behind the new one, and tapping quickly between two tabs could leave them
  stuck mid-fade for a moment (most visible on iPhone).

## 1.1.0 (8) — 2026-10-30

### Fixed
- A set could lose a value or an edit: a tick made right after typing could be undone by the
  typed value or undo it, typing a weight could clear reps the screen hadn't caught up with, and
  "copy previous" could be overwritten by a value still waiting to save (#22).
- Typing a lone "." as a weight no longer turns the set into a bodyweight set without saying so;
  reps and effort reject "8,5" instead of clearing the field (#23).
- Exercise history no longer shows volume or a 1RM for weighted holds such as a plank with a
  plate, matching the website and the workout summary (#23).
- Starting weights from onboarding treat a single rep as its own 1RM, as everywhere else (#23).
- The keypad's +2.5 then Done no longer reverts the weight (#19).
- Between midnight and 01:00 (02:00 in summer) the app treated "today" as yesterday: a finished
  deload week still lightened workouts, yesterday's scheduled workout still showed as upcoming,
  and a deload applied then started a day early. "Today" is now the phone's date everywhere (#29).

### Changed
- A save or action that fails now says so ("Couldn't save. Try again.") instead of the app
  closing or nothing happening. A sign-in link that doesn't work says so too (#27).
- Decimal commas work everywhere a number is typed, including the website's body-weight log
  ("82,5") in every browser (#23).

### Also in this release (from 1.0.1, which was never uploaded)
- Backup and sync only ever download your own account's data, ready for coaching features.
- When it syncs, the app reports its version number (see the updated privacy policy).

## 1.0.1 (7)

Never uploaded; its changes shipped in 1.1.0.
- Backup and sync only ever download your own account's data, ready for coaching features.
- When it syncs, the app reports its version number (see the updated privacy policy).

## 1.0.0 (6) — 2026-10-25

- Fixed typing in the exercise search: letters no longer go missing or jump around.

## 0.11.0 (5) — 2026-10-25

- Time planks and other holds in seconds.
- Sign in to backup with a password as well as an emailed code.
- Safer sign-in: links only work on the phone that asked.
- Undo when you delete a set.
- Faster start-up and smoother logging.
- Clearer screens, loading states and messages throughout.

## 0.10.0 (3) — 2026-10-25

First production release (Sweden only).
