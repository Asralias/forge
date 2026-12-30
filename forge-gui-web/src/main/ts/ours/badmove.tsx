// Ours, not Forge's. The Bad move button. It saves what the computer did wrong with the turn and the board, for the pilot training project

import { render } from 'preact';
import { useEffect, useRef, useState } from 'preact/hooks';
import { Backdrop } from '../dialog';
import type { Actions } from '../actions';
import type { Model } from '../model';

const MOST = 1000;

function BadMove({ actions }: { actions: Actions }) {
  const [open, setOpen] = useState(false);
  const [text, setText] = useState('');
  const box = useRef<HTMLTextAreaElement>(null);
  useEffect(() => { if (open) box.current?.focus(); }, [open]);
  const save = () => {
    if (!text.trim()) return;
    actions.badMove(text.trim());
    setText('');
    setOpen(false);
  };
  return (
    <>
      <button type="button" class="ours-bad" onClick={() => setOpen(true)} title="Note something the computer did wrong">Bad move</button>
      {open && (
        <Backdrop cls="ours-back" dismiss={() => setOpen(false)} onKeyDown={e => {
          // The game's own shortcuts must not hear what is typed here
          e.stopPropagation();
          if (e.key === 'Escape') setOpen(false);
          if (e.key === 'Enter' && (e.ctrlKey || e.metaKey)) save();
        }}>
          <div class="dialog ours-dialog" role="dialog" aria-label="Bad move">
            <h3>What did the computer do wrong?</h3>
            <p class="hint">Say which deck, what it did, and what it should have done. The turn and the board are saved for you.</p>
            <textarea ref={box} rows={4} maxLength={MOST} value={text} placeholder="The computer attacked with everything and left no blockers. It should have kept two back."
              onInput={e => setText(e.currentTarget.value)} />
            <div class="actions">
              <button type="button" onClick={() => setOpen(false)}>Cancel</button>
              <button type="button" class="primary" disabled={!text.trim()} onClick={save}>Save note</button>
            </div>
          </div>
        </Backdrop>
      )}
    </>
  );
}

let root: HTMLElement | null = null;

/** Shows the button for as long as the match is on screen. */
export function renderBadMove(model: Model, actions: Actions): void {
  if (!root) {
    root = document.createElement('div');
    root.id = 'ours';
    document.body.append(root);
  }
  render(model.screen === 'playing' ? <BadMove actions={actions} /> : null, root);
}
