'use strict';

let recentTracks = [];
let sleepRemaining = 0;
let undoTitle = '';
let undoTimeout;

function queueOptions(item) {
  const body = playlistDialog(item.title);
  body.append(button('Play next', 'btn button-glass', () => {
    native?.editQueue('next', -1, -1, JSON.stringify(item));
    sheet.close();
    notify('Playing next');
  }, 'skip-end-fill'), button('Add to queue', 'btn button-glass', () => {
    sheet.close();
    playItem(item, true);
  }, 'plus-lg'));
}

function queueRows(body, controls) {
  const indices = playback.order;
  const save = button('Save queue', 'btn', () =>
    namePlaylist(null, indices.map(index => playback.queue[index]), 'My queue'));
  save.id = 'save-queue';
  byId('sheet-title').after(save);
  body.append(controls, element('h3', 'queue-label', 'Now playing'),
    itemView(playback.queue[playback.current], { active: true, choose: () => native?.control('toggle', 0) }));
  const heading = element('div', 'queue-heading');
  heading.append(element('h3', 'queue-label', 'Up next'));
  if (indices.length > 1) heading.append(button('Clear upcoming', 'btn', async () => {
    if (await confirmAction('Clear upcoming songs?', 'Clear')) {
      undoTitle = '';
      native?.editQueue('clear', -1, -1, '');
    }
  }));
  body.append(heading);
  if (undoTitle) {
    const undo = element('div', 'queue-undo');
    undo.append(element('span', 'item-title', 'Removed ' + undoTitle), button('Undo', 'btn', () => {
      undoTitle = '';
      undo.remove();
      native?.editQueue('undo', -1, -1, '');
    }));
    body.append(undo);
  }
  const rows = element('div', 'item-list');
  if (indices.length === 1) rows.append(element('p', 'sheet-copy', 'No upcoming songs'));
  for (const index of indices.slice(1)) {
    const track = playback.queue[index];
    const row = itemView(track, { choose: () => native?.control('queue', index) });
    const remove = () => {
      undoTitle = track.title || 'song';
      clearTimeout(undoTimeout);
      undoTimeout = setTimeout(() => {
        undoTitle = '';
        sheet.querySelector('.queue-undo')?.remove();
      }, 8000);
      native?.editQueue('remove', index, -1, '');
    };
    const handle = iconButton('Reorder ' + track.title, 'list', () => {
      const menu = playlistDialog('Move song');
      const position = indices.indexOf(index);
      for (const [label, target] of [['Play next', 1], ['Move up', position - 1], ['Move down', position + 1]]) {
        if (target > 0 && target < indices.length && target !== position) {
          menu.append(button(label, 'btn button-glass', () => {
            native?.editQueue('move', index, indices[target], '');
            showSheet('queue');
          }));
        }
      }
      menu.append(button('Back to queue', 'btn button-glass', () => showSheet('queue')));
    }, 'drag-handle');
    row.append(iconButton('Remove ' + track.title, 'x-lg', remove), handle);
    row.dataset.index = index;
    queueGesture(row, handle, remove);
    rows.append(row);
  }
  body.append(rows);
}

function queueGesture(row, handle, remove) {
  let start, target, dragged;
  row.classList.add('queue-row');
  row.addEventListener('pointerdown', event => {
    if (!event.isPrimary || event.button !== 0) return;
    dragged = false;
    event.target.setPointerCapture(event.pointerId);
    start = { x: event.clientX, y: event.clientY, moving: handle.contains(event.target) };
  });
  row.addEventListener('pointermove', event => {
    if (!start || !event.isPrimary) return;
    const dx = event.clientX - start.x;
    const dy = event.clientY - start.y;
    if (!dragged && Math.abs(start.moving ? dy : dx) < 9) return;
    dragged = true;
    if (!row.hasPointerCapture(event.pointerId)) row.setPointerCapture(event.pointerId);
    if (start.moving) {
      target?.classList.remove('drop-target');
      target = document.elementFromPoint(event.clientX, event.clientY)?.closest('.queue-row');
      target?.classList.add('drop-target');
      const bounds = sheet.getBoundingClientRect();
      if (event.clientY > bounds.bottom - 45) sheet.scrollTop += 12;
      if (event.clientY < bounds.top + 45) sheet.scrollTop -= 12;
    } else {
      row.style.transform = 'translateX(' + dx + 'px)';
      row.classList.toggle('removing', Math.abs(dx) > 72);
    }
  });
  function finish(event) {
    if (!start) return;
    row.style.transform = '';
    row.classList.remove('removing');
    target?.classList.remove('drop-target');
    if (dragged && event.type === 'pointerup') {
      if (start.moving && target && target !== row) {
        native?.editQueue('move', +row.dataset.index, +target.dataset.index, '');
      } else if (!start.moving && Math.abs(event.clientX - start.x) > 72) remove();
    }
    target = start = null;
  }
  row.onpointerup = row.onpointercancel = finish;
  row.addEventListener('click', event => {
    if (dragged && event.detail) event.stopImmediatePropagation();
  }, true);
}

function recentHome() {
  if (!recentTracks.length) return;
  const seen = new Set();
  const unique = recentTracks.filter(track => !seen.has(track.id) && seen.add(track.id));
  displayItems(content, unique.slice(0, 12), { cards: true, title: 'Play Again' });
  const heading = element('div', 'queue-heading');
  heading.append(element('h2', '', 'Recently Played'), button('See all', 'btn', () => {
    const body = playlistDialog('Recently Played');
    let day;
    for (const track of recentTracks) {
      const date = new Date(track.at).toLocaleDateString(undefined, { weekday: 'short', month: 'short', day: 'numeric', year: 'numeric' });
      if (date !== day) body.append(element('h3', 'queue-label', date));
      day = date;
      const list = element('div', 'item-list');
      list.append(itemView(track));
      body.append(list);
    }
  }));
  content.append(heading);
  displayItems(content, recentTracks.slice(0, 3));
}

function librarySettings(settings) {
  const label = element('label', 'settings-switch');
  const remember = element('input', 'form-check-input');
  remember.type = 'checkbox';
  remember.checked = native?.remembers() ?? true;
  remember.onchange = () => native?.history(remember.checked, false);
  label.append(remember, document.createTextNode('Save listening history on this device'));
  settings.append(label, button('Clear listening history', 'btn button-glass', async () => {
    if (await confirmAction('Clear listening history?', 'Clear')) native?.history(remember.checked, true);
  }), element('h2', '', 'Playlist backup'),
  button('Export playlists', 'btn button-glass', () => {
    const playlists = storedList('device-playlists');
    if (!playlists.length) return notify('No local playlists to export');
    native?.playlists(JSON.stringify({ version: 1, playlists }));
  }), button('Import playlists', 'btn button-glass', () => native?.playlists('')));
}

function parseBackup(text) {
  const data = JSON.parse(text);
  if (data.version !== 1 || !Array.isArray(data.playlists) || !data.playlists.length) throw Error();
  return data.playlists.map(list => {
    if (typeof list.name !== 'string' || !list.name.trim() || list.name.length > 120 || !Array.isArray(list.tracks)) throw Error();
    const tracks = list.tracks.map(({ id, title, artist = '', art = '' }) => {
      if (typeof id !== 'string' || !/^[a-zA-Z0-9_-]{11}$/.test(id) ||
          ![title, artist, art].every(value => typeof value === 'string' && value.length <= 4096)) throw Error();
      return { id, title, artist, art };
    });
    return { id: crypto.randomUUID(), name: list.name, tracks };
  });
}

async function restoreLists(text) {
  let lists;
  try { lists = parseBackup(text); }
  catch { return notify('Invalid Melodix playlist backup'); }
  if (await confirmAction('Add ' + lists.length + ' playlists and keep existing ones?', 'Import')) {
    if (saveLists(storedList('device-playlists').concat(lists))) notify('Playlists imported');
  }
}

function timerDescription() {
  if (sleepRemaining === -1) return 'Stopping after this song';
  if (sleepRemaining > 0) return time(sleepRemaining) + ' remaining';
  return 'Fade out over the last 5 seconds, then pause.';
}

function sleepMenu() {
  const body = playlistDialog('Sleep timer');
  const description = element('p', 'sheet-copy', timerDescription());
  description.id = 'timer-description';
  body.append(description);
  const set = minutes => { native?.sleep(minutes); sheet.close(); };
  const presets = element('div', 'library-links');
  for (const minutes of [15, 30, 45, 60]) {
    presets.append(button(minutes + ' min', 'btn button-glass', () => set(minutes)));
  }
  const form = element('form', 'search-form');
  const field = element('input', 'form-control');
  Object.assign(field, { type: 'number', min: '1', max: '1440', required: true, placeholder: 'Custom minutes' });
  field.setAttribute('aria-label', 'Custom minutes');
  form.append(field, element('button', 'btn button-accent', 'Start'));
  form.onsubmit = event => { event.preventDefault(); set(+field.value); };
  body.append(presets, form, button('End of song', 'btn button-glass', () => set(-1)));
  if (sleepRemaining) body.append(button('Cancel timer', 'btn button-glass', () => set(0)));
}
