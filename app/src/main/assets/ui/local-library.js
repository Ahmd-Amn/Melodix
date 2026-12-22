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

function namePlaylist(id, track) {
  const lists = storedList('device-playlists');
  const list = lists.find(entry => entry.id === id);
  const body = playlistDialog(list ? 'Rename playlist' : 'Create playlist');
  const form = element('form', 'search-form');
  const field = element('input', 'form-control');
  field.setAttribute('aria-label', 'Playlist name');
  field.placeholder = 'Playlist name';
  field.maxLength = 120;
  field.required = true;
  field.value = list?.name || '';
  const save = element('button', 'btn button-accent', 'Save');
  form.append(field, save);
  form.onsubmit = async event => {
    event.preventDefault();
    const name = field.value.trim();
    if (!name) return field.focus();
    if (!list && !await confirmAction('Create playlist “' + name + '”?', 'Create')) return;
    if (list) list.name = name;
    else lists.push({ id: crypto.randomUUID(), name, tracks: track ? [track] : [] });
    saveLists(lists);
  };
  body.append(form);
  field.focus();
}

function choosePlaylist(track) {
  const body = playlistDialog('Save to playlist');
  const lists = storedList('device-playlists');
  body.append(button('New playlist', 'btn button-accent', () => namePlaylist(null, track)));
  for (const list of lists) {
    const control = button(list.name, 'btn button-glass', () => {
      list.tracks.push(track);
      saveLists(lists);
    });
    control.disabled = list.tracks.some(item => item.id === track.id);
    body.append(control);
  }
}

function localLibrary() {
  const section = element('section', 'section');
  section.append(element('h2', '', 'On this device'), button('Create playlist', 'btn button-accent', () => namePlaylist()));
  for (const list of storedList('device-playlists')) {
    section.append(button(list.name + ' · ' + list.tracks.length, 'btn button-glass', () => {
      history.push(route);
      navigate({ type: 'local', origin: 'library', key: list.id }, true);
    }));
  }
  content.append(section);
}

function renderLocal() {
  const lists = storedList('device-playlists');
  const list = lists.find(entry => entry.id === route.key);
  if (!list) return localLibrary();
  const play = button('Play playlist', 'btn button-accent', () => native?.playLocal(JSON.stringify(list.tracks)), 'play-fill');
  play.disabled = !list.tracks.length;
  content.append(canvasWithPlay('', list.tracks, play), heading(list.name),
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
