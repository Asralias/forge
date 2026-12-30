# Our changes to Forge

This fork is a cut-down Forge Web for one person: Commander against the computer, on one laptop, with every game saved for training a pilot.
Forge's own code is kept, even the parts that are hidden, so its updates still merge. The changes inside Forge's files are kept to a few lines each, and most have a comment that starts with "Ours:".

Forge is licensed under GPL v3, and so is this. If the app is ever shared, its source has to be shared too.

## New files (never clash with an update)

| File | What it does |
| --- | --- |
| `forge-gui-web/src/main/java/forge/web/lab/GameRecorder.java` | Saves each game, and the Bad move notes, to one JSON file |
| `forge-gui-web/src/main/java/forge/web/deck/OurLists.java` | Tidies a pasted list before Forge reads it |
| `forge-gui-web/src/main/ts/ours/start.tsx` | The first page, the 1v1 / Pod of 4 switch, and the rules that keep a table on Commander |
| `forge-gui-web/src/main/ts/ours/badmove.tsx` | The Bad move button and its box |
| `forge-gui-web/src/main/resources/web/css/ours.css` | How those look |
| `forge-gui-web/src/test/java/forge/web/GameRecorderTest.java` | Tests what a saved game says |
| `OUR-CHANGES.md` | This list |

## Forge files we edited (check these when an update clashes)

All are under `forge-gui-web/src/main/`.

| File | What changed |
| --- | --- |
| `java/forge/web/WebServer.java` | Only this computer can connect |
| `java/forge/web/ServerControl.java` | The port is never opened on the router |
| `java/forge/web/console/ServerConsole.java` | No invite links, port forwarding or host password in the window |
| `java/forge/web/WebSession.java` | Handles the Bad move message |
| `java/forge/web/protocol/FromBrowser.java` | Defines the Bad move message |
| `java/forge/web/match/NetplaySeat.java` | Starts the recorder once the table knows its game, and saves when one is left early |
| `java/forge/web/deck/DeckImport.java` | One line that calls `OurLists` |
| `ts/menu.tsx` | Shows our two buttons in place of Forge's list |
| `ts/lobby/lobby.tsx` | Shows our switch in place of Forge's options, with no way to add or remove a seat |
| `ts/deck/deckfinder.tsx` | Your decks show for a computer seat, and there is no format to pick |
| `ts/dock.tsx` | No player list when you are the only one connected |
| `ts/main.ts`, `ts/actions.ts` | Connect the parts above |
| `resources/web/index.html` | Loads `ours.css` |

## What a saved game holds

`status` (finished or unfinished), `turns`, `winner`, one entry per seat (deck, commander, cards, person or computer, which AI, result, life), `badMoves` and the full `log`.
A real draw is `finished` with no `winner`. A game you left is `unfinished`, but every seat that was already out still has its result.
Seats are called Seat 1, Seat 2 and so on. The name you play under is never written.

`ai` is `standard` for every computer seat. When the pilot is added, that is the field that says which one played.
