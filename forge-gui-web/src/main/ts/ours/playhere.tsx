// Ours, not Forge's. The page for a second device: one person plays here, so it offers to move the game to this device instead of a seat of its own

import { Wordmark } from '../header';
import { changeUi } from '../ui';
import type { Actions } from '../actions';
import type { Model } from '../model';

/** Whether another device holds the host's place. The first hello brings the looks, and nothing is known before it. */
export const playedElsewhere = (model: Model): boolean => !!model.looks && !model.host && !model.canClaimHost;

export function PlayHere({ model, actions }: { model: Model; actions: Actions }) {
  const playing = model.presence.some(p => p.host && (p.doing === 'playing' || p.doing === 'watching'));
  return (
    <div class="menu-page start">
      <Wordmark />
      <section class="start-card ours-here">
        <h2>Commander Lab is open on another device</h2>
        <p>{playing ? 'Your game is safe. Move it here and carry on from the same point.' : 'Move it here to play on this device.'}</p>
        <div class="start-buttons"><button type="button" class="primary" onClick={() => actions.playHere()}>Play here</button></div>
      </section>
      <p class={model.error ? 'menu-note bad' : 'menu-note'}>{model.error ?? ''}</p>
    </div>
  );
}

/** The game has moved to another device, so nothing opened over it here stays open. */
export function movedAway(model: Model): void {
  model.editor = null;
  model.hostChoice = null;
  model.lobby = null;
  changeUi(u => {
    u.importer = null;
    u.picker = null;
    u.browse = null;
    u.gameMenu = null;
    u.concedeAsk = false;
    u.optionsOpen = false;
    u.volumeOpen = false;
    u.renaming = false;
  });
}
