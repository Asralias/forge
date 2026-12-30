// Ours, not Forge's. The first page: play Commander against the computer, or manage decks. It replaces the menu's longer list

import { Mode } from '../menu';
import { changeUi } from '../ui';
import type { Actions } from '../actions';
import type { LobbyTable } from '../protocol';

export function OurModes({ actions }: { actions: Actions }) {
  return (
    <div class="modes ours-modes">
      <Mode id="play" name="Play Commander" blurb="Against the computer, 1v1 or a pod of four" onClick={() => actions.openLobby(false)} />
      <Mode id="editor" name="My Decks" blurb="Add a deck, or change one you have" onClick={() => {
        changeUi(u => { u.browse = { format: 'Commander' }; });
        actions.browseFormat('Commander');
      }} />
    </div>
  );
}

// Each correction is asked for a few times at most, so a setting the server refuses cannot loop
const tries = new Map<string, number>();
export function resetTable(): void {
  tries.clear();
}

/** Keeps the table on what this version offers: one Commander game with no variants, teams, tournament or bracket limit. */
export function keepToCommander(lobby: LobbyTable | null, actions: Actions): void {
  if (!lobby?.host || lobby.shareable) return;
  const fix = (name: string, wrong: boolean, act: () => void) => {
    const n = tries.get(name) ?? 0;
    if (!wrong || n >= 3) return;
    tries.set(name, n + 1);
    act();
  };
  fix('tourney', !!lobby.tourney, () => actions.setTableTourney(null));
  fix('format', lobby.format !== 'Commander', () => actions.setFormat('Commander'));
  if (lobby.format !== 'Commander') return;
  fix('match', lobby.gamesPerMatch !== 1, () => actions.setMatchLength(1));
  fix('bracket', lobby.maxBracket !== 5, () => actions.setMaxBracket(5));
  fix('teams', lobby.teams !== 0, () => actions.setTeams(0));
  for (const v of lobby.variantsOn) fix(`variant ${v}`, true, () => actions.setVariant(v, false));
  fix('seats', lobby.seats.length !== 2 && lobby.seats.length !== 4, () => actions.setPlayerCount(lobby.seats.length > 2 ? 4 : 2));
}

/** The one choice the table offers: how many players. */
export function OurBar({ lobby, actions, preview }: { lobby: LobbyTable; actions: Actions; preview: (count: number | null) => void }) {
  return (
    <div class="match-bar ours-bar">
      <div class="fields"><div class="field">
        <span class="field-name">Players</span>
        <span class="count" role="group" aria-label="Players" onPointerLeave={() => preview(null)}>
          {([[2, '1v1'], [4, 'Pod of 4']] as const).map(([n, name]) => (
            <button key={n} aria-pressed={n === lobby.seats.length} onPointerEnter={() => preview(n < lobby.seats.length ? n : null)}
              onClick={() => { preview(null); actions.setPlayerCount(n); }}>{name}</button>
          ))}
        </span>
      </div></div>
    </div>
  );
}
