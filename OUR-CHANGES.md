# Our changes to Forge

This fork is a cut-down Forge Web for one person: Commander against the computer, run from one laptop, with every game saved for training a pilot.
Forge's own code is kept, even the parts that are hidden, so its updates still merge. The changes inside Forge's files are kept to a few lines each, and most have a comment that starts with "Ours:".

Forge is licensed under GPL v3, and so is this. If the app is ever shared, its source has to be shared too.

## New files (never clash with an update)

| File | What it does |
| --- | --- |
| `forge-gui-web/src/main/java/forge/web/lab/GameRecorder.java` | Saves each game, and the Bad move notes, to one JSON file |
| `forge-gui-web/src/main/java/forge/web/deck/OurLists.java` | Tidies a pasted list before Forge reads it |
| `forge-gui-web/src/main/ts/ours/start.tsx` | The first page, the 1v1 / Pod of 4 switch, and the rules that keep a table on Commander |
| `forge-gui-web/src/main/ts/ours/badmove.tsx` | The Bad move button and its box |
| `forge-gui-web/src/main/resources/web/css/ours.css` | How those look, and what a touch screen needs |
| `forge-gui-web/src/main/ts/ours/playhere.tsx` | What a second device sees, with the Play here button that moves the game to it |
| `forge-gui-web/src/main/java/forge/web/lab/HomeDoor.java` | Lets devices on the home network in, only while the setting is on |
| `forge-gui-web/src/main/java/forge/web/lab/HomeNetwork.java` | Finds this computer's home network addresses |
| `forge-gui-web/src/main/java/forge/web/lab/QrCode.java` | Draws the code an iPad scans |
| `forge-gui-web/src/main/java/forge/web/console/HomeNetworkBox.java` | The home network setting in the small window |
| `forge-gui-web/src/test/java/forge/web/HomeNetworkTest.java` | Tests who is let in, and that a game moves between devices |
| `forge-ai/src/main/java/forge/ai/pilot/GenericPilot.java` | The pilot: plays a computer seat by the plan for its deck. The same file is in the private training kit, so change both together |
| `forge-gui/res/ai/My pilot.ai` | Makes the pilot a choice for a seat. A copy of `Default.ai`, and a test checks that it stays one |
| `forge-gui-web/src/main/java/forge/web/lab/PilotPlans.java` | Where the pilot finds its plans |
| `forge-gui-web/src/main/java/forge/web/lab/LabFolders.java` | Where games are saved and plans are read, the same however the app is started |
| `forge-gui-web/src/test/java/forge/web/lab/LabFoldersTest.java` | Tests that |
| `forge-gui-web/src/test/java/forge/web/PilotSeatTest.java` | Tests the pilot in several seats at once |
| `forge-gui-web/src/test/java/forge/web/GameRecorderTest.java` | Tests what a saved game says |
| `OUR-CHANGES.md` | This list |

## Forge files we edited (check these when an update clashes)

The pilot's few lines in Forge's AI are marked "pilot hook", under `forge-ai/src/main/java/forge/ai/`: `AiController.java`, `AiCostDecision.java`, `PlayerControllerAi.java` and `ability/CharmAi.java`. In `AiProfileUtil.java`, a random AI profile is never the pilot.

The rest are under `forge-gui-web/src/main/`.

| File | What changed |
| --- | --- |
| `java/forge/web/WebServer.java` | Only this computer can connect, unless the home network setting is on |
| `java/forge/web/ServerControl.java` | The port is never opened on the router. Holds the home network setting, and the app does not quit by itself while it is on |
| `java/forge/web/console/ServerConsole.java` | No invite links, port forwarding or host password in the window. Shows the home network setting, and asks before closing while a game is on |
| `java/forge/web/WebSession.java` | Handles the Bad move and Play here messages |
| `java/forge/web/protocol/FromBrowser.java` | Defines the Bad move and Play here messages |
| `java/forge/web/WebHub.java` | Play here swaps which device holds the host's seat, and a device that comes back gets its free seat again |
| `java/forge/web/match/NetplaySeat.java` | Starts the recorder once the table knows its game, and saves when one is left early |
| `java/forge/web/deck/DeckImport.java` | One line that calls `OurLists` |
| `java/forge/web/WebMain.java` | One line that tells the pilot where its plans are |
| `ts/menu.tsx` | Shows our two buttons in place of Forge's list |
| `ts/lobby/lobby.tsx` | Shows our switch in place of Forge's options, with no way to add or remove a seat. The only ways to play offered for a seat are Standard AI (Forge's Default) and My pilot, also for your own seat while you spectate. A My pilot seat shows its plan, or a warning when it has none |
| `java/forge/web/lobby/Lobby.java` | Your own seat has a playstyle, for when the computer plays it. Finds the plan a My pilot seat will follow |
| `java/forge/web/protocol/ToBrowser.java` | A seat tells the page its plan |
| `ts/deck/deckfinder.tsx` | Your decks show for a computer seat, and there is no format to pick. The keyboard does not pop up on a touch screen |
| `ts/dock.tsx` | No player list or chat, as a second device is still the same person |
| `ts/screens.tsx` | A second device gets the Play here page |
| `ts/net.ts` | A tablet reconnects as soon as it wakes |
| `ts/main.ts`, `ts/actions.ts` | Connect the parts above |
| `resources/web/index.html` | Loads `ours.css` |

One edit is outside that folder: `forge-gui/src/main/java/forge/localinstance/properties/ForgeNetPreferences.java` has the setting `WEB_HOME_NETWORK`, which is off unless it is turned on.

## Playing from another device at home

Off by default. While it is on:

- The app listens on this computer's private home addresses as well as on localhost. It never listens on every address, and skips VPNs.
- A device must be on the same home network, and must have the join token, which is in the link and the code in the window. Anything else is refused.
- The router is never asked to open a port, so nothing outside the home can reach it.
- The link is plain `http`, so others on the same network could read it. Use it on a home network, not on public Wi-Fi.
- One device plays at a time. Play here moves the game, and the other device can take it back the same way.

## What a saved game holds

`status` (finished or unfinished), `turns`, `winner`, one entry per seat (deck, commander, cards, person or computer, which AI, result, life), `badMoves` and the full `log`.
A real draw is `finished` with no `winner`. A game you left is `unfinished`, but every seat that was already out still has its result.
Seats are called Seat 1, Seat 2 and so on. The name you play under is never written.

`ai` is `standard` for a seat that Forge's own AI played, or `My pilot` and its version. A seat set to the pilot also has `pilot`:

- `plan`: the plan it followed. It is missing when no plan fits the deck
- `trouble`: why the standard AI played some or all of the game instead
- `rulesUsed`: each rule the plan used, after its turn number

## The pilot

Each computer seat is set to **Standard AI** or **My pilot**. Forge's other styles (Cautious, Reckless, Experimental, Hard and Hardest) are still in `forge-gui/res/ai`, but the seat menu doesn't offer them, because a saved game would call them `standard` too. Standard AI plays as it did before the pilot was added.
The pilot reads one `.json` file per plan from `plans` in Forge's user folder. `commander-lab.properties` beside `res` can name other folders for `plans` and `games`, and the first that exists is used. `-Dforge.web.plansDir=<folder>` and `-Dforge.web.gamesDir=<folder>` win over both. Plans describe private decks, so none are kept here.
It picks the plan whose cards fit the seat's deck best, whatever the deck is called. At least 80% of the cards the plan has rules for must be in the deck.
With no plan, or if the pilot fails, the standard AI plays that seat.
