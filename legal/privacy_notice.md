# Privacy notice

Version 8 · updated 29 December 2026

Meadow helps you keep the app time limits you choose, with the help of friends you trust (your Bumblebees). This notice explains what Meadow collects, why, who can see it, and the choices you have. We've tried to keep it short and plain.

## Who runs Meadow

Meadow is an open-source project. Its source code is public at github.com/PCOffline/meadow. For any privacy question or request, open an issue there, or use the contact details published by whoever runs the copy of Meadow you use.

## What stays on your phone

- **Your detailed screen time.** Meadow reads Android's usage log to measure how long each app is open. The full history (up to 120 days) stays on your phone; only the summaries you choose to share below leave it.
- **What's on screen.** The garden keeper (an accessibility service) notices which app is in front so it can close apps whose time is up. In strict mode it also reads the words on a few system settings screens, to stop Meadow being switched off. If you limit a website, it also reads the address bar of the browser in front (Chrome or Chromium, Firefox, Edge, Samsung Internet, Brave, Opera, Vivaldi, Kiwi or DuckDuckGo), only to tell whether that site is open; any other address is let go of at once. This happens on your phone only. Meadow never reads what you type, the pages you visit or your browsing history, and never stores or sends what's on your screen.
- **Notifications from resting apps.** With notification access, Meadow hides notifications from apps whose time is up and pauses their media. It only looks at which app posted them, and never stores or sends their content.
- **Your list of installed apps,** used to let you pick apps to limit.
- **Time on the websites you limit,** measured while they're open, for the last 8 days. Only the sites you added are measured; no other site is recorded.
- **Your approximate location, only if you turn on the weather in the sky.** Meadow asks Android for your rough location (never your precise one), rounds it to about 11 km, and asks Open-Meteo for the weather there (see below). It keeps only the weather and when it was read, never where. Turn it off in Settings, or take the location permission away, and it stops.
- **Your chat key.** Your phone makes the key that opens your end-to-end encrypted chats (see below), and keeps it in a file that Android backups leave out. Google Play services backs the key up with Block Store, so that a new phone set up from your old one, or from its Google backup, can open your chats. Block Store keeps the key on your phone, for moving to a new phone. It copies the key to your Google account only when your phone has a screen lock, and then it encrypts the copy with that screen lock. Meadow's servers never get this key. Deleting your account deletes it from your phone and from Block Store.
- **Your settings and protection status:** whether strict mode is on, which permissions Meadow has, and battery settings. Nobody else can see them.

## What Meadow stores online, and why

| What | Why |
|---|---|
| Your name, picture (emoji or photo), short bio and friend code | So your Bumblebees know who you are |
| Your email address, if you add one, and how you sign in (password or emailed link) | To sign you in and recover your garden |
| Your limits (the app's or website's name, minutes and allowed hours) | So they can't be loosened without a Bumblebee's yes. Your Bumblebees see them only if you turn that on |
| Your limit presets, if you save any (a name you choose, and a limit's minutes, allowed hours and breaks) | So you can start any app's limit from one, also on a new phone. Only you see them, until you share one in a chat |
| Requests, answers, and chat messages, including photos and GIFs you send. A request includes how long you've used that app today and how much today allows. A request to change a limit also includes that limit as it is when you ask | So you and your Bumblebees can talk and decide, and see what a change changes |
| The public key of each person in a chat | So each phone can encrypt messages to the other person. A public key can't open messages |
| Today's screen time, and today's top apps with their minutes, each shared on its own | So your Bumblebees can see how you're doing. **Optional, off unless you turn it on** |
| Your progress: this week's screen time compared with last week's, how many weeks in a row it went down, and on how many of the last 7 days you kept your limits | So your Bumblebees can see how you're doing over time. **Optional, off unless you turn it on** |
| When your phone last checked in | So Meadow can tell your Bumblebees, without details, if it may have stopped working. Only Meadow's servers read it |
| Emergency unlocks: when, how long and your reason | So emergency unlocks stay rare and honest |
| An ID for each phone you're signed in on (a Firebase installation ID) | To send your notifications to the right phones. Signing out removes that phone's ID |
| Your theme, day or night choice, and which version of these documents you accepted | To keep your settings, and to ask again when the documents change |

We don't sell your data, show ads, or use analytics or tracking tools.

## Who can see what

- **Your Bumblebees** can see your name, picture, bio, the requests you send them and emergency unlocks. A request to change a limit shows them that limit as it is, also when you don't share your limits. They see each of these only if you turn it on: your limits, today's screen time, today's top apps and your progress. Nothing is shared until you choose; Meadow asks while setting up. If Meadow may have stopped working on your phone, they're told that, but not why.
- **Each Bumblebee** only sees the requests sent to them. They don't learn who else was asked, or who answered.
- **Nobody** can see who your other Bumblebees are, or whose garden you look after. Adding or removing a Bumblebee is your own business; only the person affected is told.
- **Nobody** sees your settings, strict mode or protection status.
- **Anything you share yourself,** such as your stats or a commitment, goes only where you send it.
- **People you chat with** see the messages, photos and GIFs in that chat.
- **Nobody else, not even Meadow's servers,** can read the messages you write or the photos and GIFs you send in a chat, once both of you have a version of Meadow that encrypts them. They're end-to-end encrypted: our servers store and pass on only an encrypted copy, which only your chat key and the other person's can open. Your phone gets the other person's public key from our servers, and trusts that it's theirs: Meadow can't yet show you if a key is wrong. Requests, answers, shared limits and presets, and Meadow's own notes in a chat aren't end-to-end encrypted, so that Meadow's servers can act on them. Messages sent before both of you had that version stay as they were sent.

## Where your data is kept

Meadow uses Google Firebase (Authentication, Cloud Firestore, Cloud Functions, Cloud Storage, Cloud Messaging, Installations and Hosting) to store and move your data. Google processes it on behalf of whoever runs your copy of Meadow. Your data is stored in the locations they chose when setting it up (for example, in Europe or the United States); some services, such as sign-in and notifications, may process it in the United States. Data is encrypted in transit and at rest, and security rules only let the right people read it.

If you ask for a sign-in link, Firebase emails it to you.

Your phone keeps a copy of the chat photos and GIFs it has shown, so they open quickly, until you sign out. It also keeps a copy of what Meadow loaded, such as your limits, requests and encrypted messages, so that Meadow works without a connection. That copy can stay on your phone after you sign out or delete your account. To delete it, uninstall Meadow, or clear its storage in Android's settings.

A notification of an end-to-end encrypted message carries the encrypted copy. Your phone opens it to show the words. A message too long to fit in a notification shows only "New message".

If you turn on the weather in the sky, your phone asks Open-Meteo (open-meteo.com) for the weather at your rounded location, at most every half an hour while Meadow is open. Open-Meteo sees that rounded location and your IP address, as with any website; Meadow's own servers never see either.

When Meadow checks for updates, your phone asks GitHub for the latest release. GitHub sees your IP address, as with any website. You can turn automatic checks off.

## How long we keep it

We keep your data until you delete it or your account. Turning off sharing today's screen time, top apps or progress deletes what you've already shared of it. Limits stay, since they're what keeps your commitments, but your Bumblebees can't see them while that's off. Photos and GIFs sent in a chat are deleted when that chat closes, when the two of you stop looking after each other's gardens. Deleting your account removes your profile, limits, limit presets, requests, chats with their photos, your profile photo and sign-in from our systems right away. Backups held by Google may take up to 30 days to expire.

## Your choices and rights

- **See and download your data:** Settings → Download my data. You get one zip file: your data, plus the photos and GIFs in your chats. Your phone opens the end-to-end encrypted messages, photos and GIFs that its key can open, and adds them. The data is written to a private folder only you can read, downloaded to your phone and then deleted from our systems. If it's never downloaded, it's deleted after a day.
- **Correct it:** edit your profile at any time.
- **Limit sharing:** Settings → Privacy.
- **Delete everything:** Settings → Delete my account.
- **Withdraw consent** for optional sharing at any time, without affecting what was shared before.
- Depending on where you live, you may also have the right to object to processing or to complain to your data protection authority.

## Children

Meadow isn't meant for children under 13. If you're under the age of digital consent where you live, please use Meadow with a parent or guardian's permission.

## Changes

If this notice changes in a way that matters, Meadow will ask you to read and accept the new version.
