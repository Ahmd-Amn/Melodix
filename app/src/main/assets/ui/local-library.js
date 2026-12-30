'use strict';

function storedList(key) {
  const list = JSON.parse(localStorage.getItem(key) || '[]');
  return Array.isArray(list) ? list : [];
}

function storeList(key, list) {
  try {
    localStorage.setItem(key, JSON.stringify(list));
    return true;
  } catch (_) {
    notify('Device storage unavailable. Changes were not saved.');
    return false;
  }
}

function rememberQuery(term) {
  const previous = storedList('recent-searches').filter(query => query.toLowerCase() !== term.toLowerCase());
  storeList('recent-searches', [term, ...previous].slice(0, 5));
}

function playlistDialog(title) {
  byId('save-queue')?.remove();
  dialogType = 'local';
  byId('sheet-title').textContent = title;
  const body = byId('sheet-content');
  body.replaceChildren();
  if (!sheet.open) sheet.showModal();
  return body;
}

function saveLists(lists) {
  if (!storeList('device-playlists', lists)) return false;
  if (sheet.open) sheet.close();
  render();
  return true;
}

function namePlaylist(id, tracks = [], suggestedName = '') {
  const lists = storedList('device-playlists');
  const list = lists.find(entry => entry.id === id);
  const body = playlistDialog(list ? 'Rename playlist' : 'Create playlist');
  const form = element('form', 'search-form');
  const field = element('input', 'form-control');
  field.setAttribute('aria-label', 'Playlist name');
  field.placeholder = 'Playlist name';
  field.maxLength = 120;
  field.required = true;
  field.value = list?.name || suggestedName.slice(0, field.maxLength);
  const save = element('button', 'btn button-accent', 'Save');
  form.append(field, save);
  form.onsubmit = async event => {
    event.preventDefault();
    const name = field.value.trim();
    if (!name) return field.focus();
    if (!list && !await confirmAction('Create playlist “' + name + '”?', 'Create')) return;
    if (list) list.name = name;
    else lists.push({ id: crypto.randomUUID(), name, tracks });
    saveLists(lists);
  };
  body.append(form);
  field.focus();
}

function choosePlaylist(items, suggestedName = '') {
  const tracks = [];
  const ids = new Set();
  for (const track of Array.isArray(items) ? items : [items]) {
    if (!ids.has(track.id)) tracks.push(track);
    ids.add(track.id);
  }
  const body = playlistDialog('Save to playlist');
  const lists = storedList('device-playlists');
  body.append(button('New playlist', 'btn button-accent', () => namePlaylist(null, tracks, suggestedName)));
  for (const list of lists) {
    const existing = new Set(list.tracks.map(item => item.id));
    const additions = tracks.filter(item => !existing.has(item.id));
    const control = button(list.name, 'btn button-glass', () => {
      list.tracks = list.tracks.concat(additions);
      saveLists(lists);
    });
    control.disabled = !additions.length;
    body.append(control);
  }
}

function localLibrary() {
  const lists = storedList('device-playlists');
  if (!lists.length) return;
  const rows = element('div', 'item-list');
  for (const list of lists) {
    const count = list.tracks.length;
    const item = { type: 'collection', title: list.name, art: list.tracks.find(track => track.art)?.art,
      artist: 'Device · ' + count + (count === 1 ? ' song' : ' songs') };
    const row = itemView(item, { choose: () => {
      history.push(route);
      navigate({ type: 'local', origin: 'library', key: list.id }, true);
    } });
    row.querySelector('button').setAttribute('aria-label', 'Open ' + list.name + ', ' + item.artist);
    rows.append(row);
  }
  content.append(rows);
}

function renderLocal() {
  const lists = storedList('device-playlists');
  const list = lists.find(entry => entry.id === route.key);
  if (!list) return navigate(pages.library, true);
  const play = iconButton('Play playlist', 'play-fill', () => native?.playLocal(JSON.stringify(list.tracks)), 'play-button');
  play.disabled = !list.tracks.length;
  content.append(canvasWithPlay('', list.tracks, play), heading(list.name), playlistControls(),
    button('Rename', 'btn button-glass', () => namePlaylist(list.id)),
    button('Delete', 'btn button-glass', () => {
      const body = playlistDialog('Delete ' + list.name + '?');
      body.append(button('Cancel', 'btn button-glass', () => sheet.close()),
        button('Delete playlist', 'btn button-accent', () => {
          if (saveLists(lists.filter(entry => entry.id !== list.id))) back();
        }));
    }));
  if (!list.tracks.length) content.append(status('Use Save to playlist on a song to add it here.'));
  const rows = element('div', 'item-list');
  content.append(rows);
  list.tracks.forEach((track, index) => {
    const row = itemView(track, { choose: () => playItem(track) });
    for (const [offset, label, symbol] of [[-1, 'Move up', 'arrow-up'], [1, 'Move down', 'arrow-down']]) {
      const to = index + offset;
      const move = iconButton(label + ': ' + track.title, symbol, () => {
        list.tracks.splice(to, 0, list.tracks.splice(index, 1)[0]);
        saveLists(lists);
      });
      move.disabled = to < 0 || to >= list.tracks.length;
      row.append(move);
    }
    row.append(iconButton('Remove ' + track.title, 'x-lg', async () => {
      if (!await confirmAction('Remove “' + track.title + '” from this playlist?', 'Remove')) return;
      list.tracks.splice(index, 1);
      saveLists(lists);
    }));
    rows.append(row);
  });
}
