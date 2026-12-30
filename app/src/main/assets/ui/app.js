'use strict';

const byId = id => document.getElementById(id);
const native = window.Melodix;
const content = byId('content');
const sheet = byId('sheet');
const fullPlayer = byId('full-player');
const pages = {
  home: { type: 'home', id: 'FEmusic_home', title: 'For you' },
  explore: { type: 'explore', id: 'FEmusic_explore', title: 'Explore' },
  search: { type: 'search', id: 'FEmusic_home', title: 'Search' },
  library: { type: 'library', id: 'FEmusic_library_landing', title: 'Your library' },
  playlists: { type: 'playlists', origin: 'library', id: 'FEmusic_liked_playlists', title: 'Your playlists' },
  settings: { type: 'settings', title: 'Settings' },
};
const catalog = new Map();
const history = [];
let connected = false;
let accountRevision = -1;
let route = pages.home;
let sequence = 0;
let pendingCatalog = null;
let search = { query: '', request: 0, loading: false, items: [] };
let playback = { queue: [], current: -1, autoplay: true };
let loadingPlaylist = '';
let importRequest = 0;
let suggestTimer;
let suggestionRequest = 0;
let timeline = { position: 0, duration: 0, seekable: false };
let dragging = false;
let dialogType = null;
let feedbackDraft = '';
let feedbackPending = false;
let feedbackStatus = '';
let noticeTimer;
let lastArtwork = '';
let pullStart = null;
let refreshRequest = null;
const pageObserver = new IntersectionObserver(entries => {
  if (!entries.some(entry => entry.isIntersecting && entry.target.isConnected)) return;
  loadNextPage();
}, { root: content, rootMargin: '0px 0px 100px 0px' });

function element(tag, classes = '', text = '') {
  const node = document.createElement(tag);
  node.className = classes;
  node.textContent = text;
  return node;
}

function icon(name) {
  const node = element('i', 'bi bi-' + name);
  node.setAttribute('aria-hidden', 'true');
  return node;
}

function button(label, classes, action, symbol) {
  const control = element('button', classes);
  control.type = 'button';
  if (symbol) control.append(icon(symbol));
  if (label) control.append(document.createTextNode(label));
  control.addEventListener('click', action);
  return control;
}

function iconButton(label, symbol, action, classes = '') {
  const control = button('', ('icon-button ' + classes).trim(), action, symbol);
  control.setAttribute('aria-label', label);
  return control;
}

function artworkUrl(url) {
  try {
    const address = new URL(url);
    if (address.protocol === 'https:' && !address.username && !address.password && !address.port &&
        /^(i9?\.ytimg\.com|(?:lh|yt)\d+\.googleusercontent\.com|yt\d+\.ggpht\.com)$/.test(address.hostname)) return address.href;
  } catch (_) {
    // Artwork is optional.
  }
  return '';
}

function playerArtworkUrl(source) {
  const url = new URL(source);
  if (/\.ytimg\.com$/.test(url.hostname)) {
    url.pathname = url.pathname.replace(
      /^(\/vi(?:_webp)?\/[\w-]{11}\/)(?:default|mqdefault|hqdefault|sddefault)(\.(?:jpg|webp))$/,
      '$1maxresdefault$2');
  } else {
    url.pathname = url.pathname.replace(/=(?:w(\d+)-h(\d+)|s(\d+))(?=-|$)/,
      (size, width, height, side) => {
        if (side) return Number(side) < 1200 ? '=s1200' : size;
        const scale = 1200 / Math.min(Number(width), Number(height));
        return Number.isFinite(scale) && scale > 1
          ? '=w' + Math.round(width * scale) + '-h' + Math.round(height * scale) : size;
      });
  }
  return url.href;
}

function setArtwork(container, url, fallback, fullSize = false) {
  container.replaceChildren(icon(fallback));
  const source = artworkUrl(url);
  if (!source) return;
  const picture = element('img');
  picture.alt = '';
  picture.loading = fullSize ? 'eager' : 'lazy';
  picture.decoding = 'async';
  picture.referrerPolicy = 'no-referrer';
  const preferred = fullSize ? playerArtworkUrl(source) : source;
  picture.addEventListener('error', () => {
    if (fullSize && picture.src !== source && picture.src.includes('/maxresdefault.')) {
      picture.src = picture.src.replace('/maxresdefault.', '/sddefault.');
    } else if (picture.src !== source) picture.src = source;
    else picture.remove();
  });
  picture.src = preferred;
  container.append(picture);
}

function playlistCanvas(art, items) {
  const canvas = element('div', 'playlist-canvas');
  canvas.setAttribute('aria-hidden', 'true');
  const direct = artworkUrl(art);
  const covers = direct ? [direct] : [...new Set(items.map(item => artworkUrl(item.art)).filter(Boolean))].slice(0, 4);
  for (const cover of covers) {
    const tile = element('span', 'art');
    setArtwork(tile, cover, 'music-note-beamed');
    canvas.append(tile);
  }
  if (!covers.length) canvas.append(icon('music-note-beamed'));
  return canvas;
}

function canvasWithPlay(art, items, play) {
  const frame = element('div', 'playlist-frame');
  frame.append(playlistCanvas(art, items), play);
  return frame;
}

function canBrowse(page = route) {
  return Boolean(page.id && (connected || ['explore', 'search'].includes(page.type) || (page.type === 'collection' && page.id !== 'VLLM')));
}

function heading(title, description = '') {
  const header = element('header', 'page-heading');
  header.append(element('h1', '', title));
  if (description) header.append(element('p', '', description));
  return header;
}

function hero() {
  if (connected) {
    const header = heading('For you');
    header.classList.add('home-heading');
    return header;
  }
  const section = element('section', 'hero glass');
  const copy = element('div', 'hero-copy');
  copy.append(element('h1', '', 'Home'));
  copy.append(button('Connect YouTube Music', 'btn button-accent', () => native?.connect()));
  section.append(copy);
  return section;
}

function status(text, options = {}) {
  const panel = element('div', 'empty glass');
  panel.setAttribute('role', 'status');
  if (options.loading) {
    const spinner = element('span', 'spinner-border spinner-border-sm');
    spinner.setAttribute('aria-hidden', 'true');
    panel.append(spinner);
  }
  panel.append(element('p', '', text));
  if (options.action) panel.append(button(options.label, 'btn button-glass', options.action));
  return panel;
}

function itemView(item, options = {}) {
  const card = options.card;
  const row = element('article', card ? 'shelf-card' : 'music-row' + (options.active ? ' active' : ''));
  const choose = options.choose ?? (() => item.type === 'collection' ? openCollection(item) : playItem(item));
  const action = button('', card ? 'card-action' : 'item-action', choose);
  action.setAttribute('aria-label', (item.type === 'collection' ? 'Open ' : 'Play ') + item.title);
  const artwork = element('span', 'art ' + (card ? 'card-art' : 'list-art'));
  const name = element('span', 'item-title', item.title);
  const subtitle = element('span', 'item-subtitle', item.artist || (item.type === 'collection' ? 'Collection' : ''));
  setArtwork(artwork, item.art, item.type === 'collection' ? 'collection' : 'music-note-beamed');
  if (card) {
    action.append(artwork, name, subtitle);
  } else {
    const text = element('span', 'item-text');
    text.append(name, subtitle);
    action.append(artwork, text);
  }
  if (options.active) action.setAttribute('aria-current', 'true');
  row.append(action);
  if (item.type !== 'collection' && !options.choose) {
    row.append(iconButton('Save ' + item.title + ' to playlist', 'music-note-list', () => choosePlaylist(item), card ? 'save-card' : 'compact'));
    row.append(iconButton('Queue options for ' + item.title, 'three-dots-vertical', () => queueOptions(item), card ? 'add-card' : 'compact'));
  }
  return row;
}

function playItem(item, append = false) {
  native?.play(JSON.stringify({ id: item.id, title: item.title, artist: item.artist, art: item.art }), append);
}

function displayItems(target, items, options = {}) {
  const section = element('section', 'section');
  if (options.title) section.append(element('h2', '', options.title));
  const rows = element('div', options.cards ? 'shelf' : 'item-list');
  for (const item of items) rows.append(itemView(item, { card: options.cards }));
  section.append(rows);
  target.append(section);
}

function updateNavigation() {
  for (const control of document.querySelectorAll('[data-page]')) {
    if (control.dataset.page === (route.origin ?? route.type)) control.setAttribute('aria-current', 'page');
    else control.removeAttribute('aria-current');
  }
}

function render(resetScroll = false) {
  const scroll = resetScroll ? 0 : content.scrollTop;
  pageObserver.disconnect();
  content.replaceChildren();
  updateNavigation();
  if (route.type === 'search') {
    renderSearch();
  } else if (route.type === 'local') {
    renderLocal();
  } else if (route.type === 'settings') {
    renderSettings();
  } else {
    if (route.type === 'home') { content.append(hero()); recentHome(); }
    else {
      if (route.type === 'collection') {
        const data = catalog.get(route.id);
        const tracks = data?.sections.flatMap(section => section.items) ?? [];
        if (route.id.startsWith('VL')) {
          const play = iconButton(loadingPlaylist === route.id ? 'Loading playlist' : 'Play playlist', 'play-fill',
            () => native?.playPlaylist(route.id), 'play-button');
          play.disabled = loadingPlaylist === route.id;
          if (play.disabled) {
            const spinner = element('span', 'spinner-border spinner-border-sm');
            spinner.setAttribute('aria-hidden', 'true');
            play.replaceChildren(spinner);
          }
          content.append(canvasWithPlay(data?.cover || route.art, tracks, play),
            button('Save to device playlist', 'btn button-glass', () => {
              const body = playlistDialog(route.title);
              dialogType = 'import';
              body.append(status('Loading full playlist…', { loading: true }));
              importRequest = ++sequence;
              native.importPlaylist(importRequest, route.id);
            }, 'music-note-list'));
        } else content.append(playlistCanvas(data?.cover || route.art, tracks));
      }
      content.append(heading(route.title));
      if (route.type === 'collection' && route.id.startsWith('VL')) content.append(playlistControls());
    }
    if (route.type === 'library') {
      const links = element('div', 'library-links');
      links.append(button('Playlists', 'btn button-glass', () => {
        history.push(route);
        navigate(pages.playlists, true);
      }), button('Create playlist', 'btn button-accent', () => namePlaylist()));
      content.append(links);
      localLibrary();
      content.append(element('h2', 'library-source', 'YouTube Music'));
      if (connected) content.append(button('Liked songs', 'btn button-glass',
        () => openCollection({ id: 'VLLM', title: 'Liked songs' })));
    }
    if (!canBrowse() && route.type !== 'home') {
      content.append(status('Connect YouTube Music to view ' + (route.type === 'playlists' ? 'your playlists.' : 'your library.'), {
        label: 'Connect YouTube Music', action: () => native?.connect(),
      }));
    } else if (canBrowse()) {
      renderCatalog();
    } else {
      const section = element('section', 'section');
      section.append(button('Search YouTube Music', 'btn glass button-glass', () => navigate(pages.search)));
      content.append(section);
    }
  }
  content.scrollTop = scroll;
}

function renderSettings() {
  content.append(heading('Settings'));
  const settings = element('section', 'empty glass settings-panel');
  settings.append(element('h2', '', 'Playback'));
  const label = element('label', 'settings-switch');
  const autoplay = element('input', 'form-check-input');
  autoplay.id = 'autoplay-setting';
  autoplay.type = 'checkbox';
  autoplay.checked = playback.autoplay;
  autoplay.addEventListener('change', () => native?.autoplay(autoplay.checked));
  label.append(autoplay, document.createTextNode('Play similar songs when the queue ends'));
  settings.append(label);
  librarySettings(settings);
  const account = element('section', 'empty glass settings-panel');
  account.append(element('h2', '', 'YouTube Music'),
    button(connected ? 'Manage connected account' : 'Connect YouTube Music',
      'btn button-glass', () => connected ? showSheet('account') : native?.connect()));
  const copyright = element('small', 'text-center', '© AhmdAmn 2026');
  const feedback = element('section', 'empty glass settings-panel');
  feedback.append(element('h2', '', 'Feedback'),
    button('Write feedback', 'btn button-glass', () => showSheet('feedback')));
  const updates = element('section', 'empty glass settings-panel');
  updates.append(element('h2', '', 'App updates'),
    button('Check for updates', 'btn button-glass', () => {
      if (native?.checkForUpdates) native.checkForUpdates();
      else notify('Open Melodix on Android to check for updates.');
    }));
  content.append(settings, account, updates, feedback, copyright);
}

function clearSuggestions() {
  clearTimeout(suggestTimer);
  if (suggestionRequest) native?.suggest?.(0, '');
  suggestionRequest = 0;
  byId('search-suggestions')?.replaceChildren();
}

function requestSuggestions(term) {
  clearSuggestions();
  if (term.length < 2 || !native?.suggest) return;
  suggestTimer = setTimeout(() => {
    suggestionRequest = ++sequence;
    native.suggest(suggestionRequest, term);
  }, 250);
}

function renderSearch() {
  content.append(heading('Search'));
  const form = element('form', 'search-form glass');
  const field = element('input', 'search-field form-control');
  field.type = 'search';
  field.setAttribute('aria-label', 'Search songs or artists or playlists');
  field.enterKeyHint = 'search';
  field.autocomplete = 'off';
  field.placeholder = 'Songs, artists, playlists';
  field.maxLength = 200;
  field.required = true;
  field.value = search.query;
  const submit = element('button', 'btn button-accent', 'Search');
  submit.type = 'submit';
  form.append(icon('search'), field, submit);
  field.id = 'search-query';
  field.addEventListener('input', () => {
    search.query = field.value;
    if (!field.value.trim()) {
      search = { query: '', request: 0, loading: false, items: [] };
      renderSearchResults();
    }
    requestSuggestions(field.value.trim());
  });
  form.addEventListener('submit', event => {
    event.preventDefault();
    const term = field.value.trim();
    if (!term) return;
    field.blur();
    beginSearch(term);
  });
  const results = element('div');
  results.id = 'search-results';
  const suggestions = element('div', 'search-suggestions');
  suggestions.id = 'search-suggestions';
  content.append(form, suggestions, results);
  renderSearchResults();
}

function renderSearchResults() {
  const results = byId('search-results');
  if (!results) return;
  results.replaceChildren();
  if (!search.submitted) {
    const recent = storedList('recent-searches');
    if (recent.length) results.append(element('h2', '', 'Recent searches'));
    for (const term of recent) results.append(button(term, 'recent-search', () => beginSearch(term), 'clock-history'));
    const data = catalog.get(route.id);
    const groups = { Songs: [], Albums: [], Playlists: [], Artists: [], Other: [] };
    const seen = new Set();
    for (const section of data?.sections ?? []) {
      for (const item of section.items) {
        if (seen.has(item.id)) continue;
        seen.add(item.id);
        const group = item.type === 'track' ? 'Songs' : item.id.startsWith('MPREb_') ? 'Albums'
          : item.id.startsWith('VL') ? 'Playlists' : item.id.startsWith('UC') ? 'Artists' : 'Other';
        groups[group].push(item);
      }
    }
    for (const [title, items] of Object.entries(groups)) {
      if (items.length) displayItems(results, items, { title, cards: true });
    }
    if (data?.loading) results.append(status('Loading recommendations…', { loading: true }));
    if (data?.error) results.append(status(data.error, { label: 'Retry', action: () => requestCatalog() }));
    return;
  }
  if (search.loading) results.append(status('Searching YouTube Music…', { loading: true }));
  if (search.error) results.append(status(search.error, { label: 'Retry', action: () => beginSearch(search.submitted, true) }));
  if (search.items.length) displayItems(results, search.items, { title: 'Results' });
  else if (search.submitted && !search.loading && !search.error) results.append(status('No matches. Try another song, artist, or playlist.'));
}

function beginSearch(term, keepResults = false) {
  clearSuggestions();
  finishRefresh(search.request);
  rememberQuery(term);
  byId('search-query').value = term;
  search = { query: keepResults ? search.query : term, submitted: term, request: ++sequence, loading: true,
    items: keepResults ? search.items : [] };
  renderSearchResults();
  if (native) native.search(search.request, term);
  else {
    search.loading = false;
    search.error = 'Search is available in the Android app.';
    renderSearchResults();
  }
}

function renderCatalog() {
  const data = catalog.get(route.id);
  const sections = data?.sections ?? [];
  if (data?.error) content.append(status(data.error, { label: 'Retry', action: () => requestCatalog(data.failedCursor) }));
  if (sections.length === 0) {
    if (!data || data.loading) content.append(status('Loading from YouTube Music…', { loading: true }));
    else if (!data.error) content.append(status('Nothing to show here yet.'));
  }
  for (const section of sections) {
    if (section.items.length === 0) continue;
    displayItems(content, section.items, { title: section.title, cards: ['home', 'explore'].includes(route.type) });
  }
  if (data?.continuation && !data.error) {
    const sentinel = element('div', 'page-sentinel');
    content.append(sentinel);
    if (data.loading) {
      sentinel.append(status('Loading more…', { loading: true }));
    } else {
      pageObserver.observe(sentinel);
    }
  }
}

function loadNextPage() {
  const data = catalog.get(route.id);
  if (!data?.continuation || data.loading || data.error || data.cursors.has(data.continuation)) return;
  requestCatalog(data.continuation);
}

function requestCatalog(cursor = '', refreshing = false) {
  if (!native || !canBrowse()) return;
  if (pendingCatalog) {
    finishRefresh(pendingCatalog.request);
    const prior = catalog.get(pendingCatalog.id);
    if (prior) prior.loading = false;
  }
  const current = catalog.get(route.id);
  const data = (cursor || refreshing) && current ? current : { sections: [], cursors: new Set() };
  data.error = '';
  data.loading = true;
  catalog.set(route.id, data);
  pendingCatalog = { request: ++sequence, id: route.id, cursor };
  if (refreshing) refreshRequest = pendingCatalog.request;
  native.browse(pendingCatalog.request, route.id, cursor);
  render();
}

function mergeSections(existing, incoming) {
  const result = existing.map(section => ({ title: section.title, items: [...section.items] }));
  for (const addition of incoming) {
    const previous = result.find(section => section.title === addition.title);
    if (!previous) {
      result.push(addition);
      continue;
    }
    const known = new Set(previous.items.map(item => item.type + ':' + item.id));
    for (const item of addition.items) {
      const key = item.type + ':' + item.id;
      if (!known.has(key)) {
        known.add(key);
        previous.items.push(item);
      }
    }
  }
  return result;
}

function navigate(destination, keepHistory = false) {
  if (route.type === 'search' && destination.type !== 'search') clearSuggestions();
  if (!keepHistory) history.length = 0;
  route = destination;
  render(true);
  const data = catalog.get(route.id);
  if (canBrowse() && !data?.received && !data?.error && pendingCatalog?.id !== route.id) requestCatalog();
}

function openCollection(collection) {
  history.push(route);
  navigate({ type: 'collection', id: collection.id, title: collection.title, art: collection.art, origin: route.origin ?? route.type }, true);
}

function confirmAction(question, action) {
  const dialog = byId('confirmation');
  if (dialog.open) return Promise.resolve(false);
  byId('confirmation-title').textContent = question;
  byId('confirmation-action').textContent = action;
  dialog.returnValue = 'cancel';
  return new Promise(resolve => {
    dialog.addEventListener('close', () => resolve(dialog.returnValue === 'confirm'), { once: true });
    dialog.showModal();
  });
}

function back() {
  if (byId('confirmation').open) {
    byId('confirmation').close('cancel');
    return true;
  }
  if (sheet.open) {
    sheet.close();
    return true;
  }
  if (fullPlayer.open) {
    fullPlayer.close();
    return true;
  }
  if (history.length) {
    navigate(history.pop(), true);
    return true;
  }
  if (route.type !== 'home') {
    navigate(pages.home);
    return true;
  }
  return false;
}

function showSheet(type) {
  dialogType = type;
  renderSheet();
  if (!sheet.open) sheet.showModal();
}

function renderSheet() {
  byId('save-queue')?.remove();
  const focusedControl = document.activeElement?.id;
  const body = byId('sheet-content');
  body.replaceChildren();
  if (dialogType === 'feedback') {
    byId('sheet-title').textContent = 'Feedback';
    const form = element('form', 'feedback-form');
    const label = element('label', '', 'Your message');
    label.htmlFor = 'feedback-message';
    const message = element('textarea', 'form-control');
    message.id = label.htmlFor;
    message.rows = 5;
    message.maxLength = 4000;
    message.required = true;
    message.value = feedbackDraft;
    message.readOnly = feedbackPending;
    const status = element('p', 'sheet-copy', feedbackStatus);
    status.setAttribute('role', 'status');
    const submit = element('button', 'btn button-accent', 'Send');
    submit.type = 'submit';
    submit.disabled = feedbackPending || !feedbackDraft.trim();
    message.addEventListener('input', () => {
      feedbackDraft = message.value;
      submit.disabled = !feedbackDraft.trim();
      feedbackStatus = status.textContent = '';
    });
    form.addEventListener('submit', event => {
      event.preventDefault();
      if (submit.disabled || feedbackPending) return;
      if (typeof native?.submitFeedback !== 'function') {
        feedbackStatus = status.textContent = 'Open the Melodix app to send your message.';
        return;
      }
      feedbackPending = true;
      message.readOnly = submit.disabled = true;
      feedbackStatus = status.textContent = 'Sending…';
      native.submitFeedback(feedbackDraft);
    });
    form.append(label, message, status, submit);
    body.append(form);
    return;
  }
  if (dialogType === 'account') {
    byId('sheet-title').textContent = 'YouTube Music';
    body.append(button('Disconnect account', 'btn button-glass', () => {
      sheet.close();
      native?.disconnect();
    }));
    return;
  }
  byId('sheet-title').textContent = 'Queue';
  if (!playback.queue.length) {
    body.append(element('p', 'sheet-copy', 'Queue is empty.'));
    return;
  }
  const controls = element('div', 'library-links queue-controls');
  const shuffle = button('Shuffle', 'btn button-glass d-flex align-items-center gap-2',
    () => native?.control('shuffle', 0), 'shuffle');
  shuffle.id = 'queue-shuffle';
  shuffle.setAttribute('aria-pressed', String(Boolean(playback.shuffle)));
  const repeat = button(['Repeat off', 'Repeat one', 'Repeat all'][playback.repeat] ?? 'Repeat off',
    'btn button-glass d-flex align-items-center gap-2', () => native?.control('repeat', 0), 'repeat');
  repeat.id = 'queue-repeat';
  controls.append(shuffle, repeat);
  queueRows(body, controls);
  if (focusedControl === shuffle.id || focusedControl === repeat.id) byId(focusedControl).focus();
}

function playlistControls() {
  const controls = element('div', 'd-flex gap-2 flex-wrap my-3');
  for (const command of ['shuffle', 'repeat']) {
    const control = button('', 'btn button-glass d-flex align-items-center gap-2',
      () => native?.control(command, 0));
    control.id = 'playlist-' + command;
    controls.append(control);
  }
  syncPlaylistControls(controls);
  return controls;
}

function syncPlaylistControls(container) {
  const shuffle = container.querySelector('#playlist-shuffle');
  if (!shuffle) return;
  const repeat = container.querySelector('#playlist-repeat');
  shuffle.replaceChildren(icon('shuffle'), playback.shuffle ? 'Shuffle on' : 'Shuffle off');
  shuffle.setAttribute('aria-pressed', String(Boolean(playback.shuffle)));
  repeat.replaceChildren(icon(playback.repeat === 1 ? 'repeat-1' : 'repeat'),
    ['Repeat off', 'Repeat one', 'Repeat all'][playback.repeat] ?? 'Repeat off');
  repeat.setAttribute('aria-pressed', String(Boolean(playback.repeat)));
}

function renderPlayback() {
  syncPlaylistControls(content);
  const item = playback.queue[playback.current];
  byId('player').hidden = !item;
  if (!item && fullPlayer.open) fullPlayer.close();
  const autoplay = byId('autoplay-setting');
  if (autoplay) autoplay.checked = playback.autoplay ?? true;
  const artwork = item?.art ?? '';
  if (lastArtwork !== artwork) {
    setArtwork(byId('player-art'), artwork, 'music-note-beamed');
    setArtwork(byId('full-art'), artwork, 'music-note-beamed', true);
    lastArtwork = artwork;
  }
  const title = item?.title || 'Nothing playing';
  const subtitle = playback.retrying ? 'Retrying audio…' : playback.error ? 'Couldn’t play this track. Tap retry.'
    : playback.loading ? 'Loading audio…' : item?.artist || '';
  byId('player-title').textContent = byId('full-title').textContent = title;
  byId('player-subtitle').textContent = byId('full-subtitle').textContent = subtitle;
  for (const id of ['play', 'full-play']) {
    const play = byId(id);
    play.setAttribute('aria-label', playback.retrying ? 'Pause retrying' : playback.error ? 'Retry playback' : playback.playing ? 'Pause' : 'Play');
    play.replaceChildren(icon(playback.retrying ? 'pause-fill' : playback.error ? 'arrow-clockwise' : playback.playing ? 'pause-fill' : 'play-fill'));
    play.disabled = !item;
  }
  byId('previous').disabled = !item;
  byId('next').disabled = byId('full-next').disabled =
    !(playback.next ?? playback.current < playback.queue.length - 1);
  byId('full-shuffle').setAttribute('aria-pressed', String(Boolean(playback.shuffle)));
  const repeat = byId('full-repeat');
  repeat.setAttribute('aria-label', ['Repeat off', 'Repeat one', 'Repeat all'][playback.repeat] ?? 'Repeat off');
  repeat.setAttribute('aria-pressed', String(Boolean(playback.repeat)));
  repeat.replaceChildren(icon(playback.repeat === 1 ? 'repeat-1' : 'repeat'));
  if (sheet.open && dialogType === 'queue') renderSheet();
}

function time(milliseconds) {
  const seconds = Math.floor(Math.max(0, milliseconds) / 1000);
  return Math.floor(seconds / 60) + ':' + String(seconds % 60).padStart(2, '0');
}

function describePosition(seek, position) {
  const elapsed = time(position);
  const description = timeline.duration ? elapsed + ' of ' + time(timeline.duration) : elapsed;
  if (seek.getAttribute('aria-valuetext') !== description) seek.setAttribute('aria-valuetext', description);
  seek.style.setProperty('--seek-position', (Number(seek.value) / 10) + '%');
  byId('elapsed').textContent = elapsed;
}

function renderPosition() {
  const seek = byId('seek');
  seek.disabled = !timeline.seekable || !timeline.duration;
  if (!dragging) {
    seek.value = timeline.duration ? Math.round(1000 * timeline.position / timeline.duration) : 0;
    describePosition(seek, timeline.position);
  }
  byId('duration').textContent = time(timeline.duration);
}

function notify(message) {
  const notice = byId('notice');
  notice.textContent = message;
  notice.hidden = false;
  clearTimeout(noticeTimer);
  noticeTimer = setTimeout(() => { notice.hidden = true; }, 3600);
}

function showRefresh(message) {
  const indicator = byId('refresh-status');
  indicator.textContent = message;
  indicator.hidden = !message;
}

function finishRefresh(request) {
  if (refreshRequest !== request) return;
  refreshRequest = null;
  showRefresh('');
}

function refreshScreen() {
  if (route.type === 'search' && search.submitted && !search.loading && native) {
    showRefresh('Refreshing search…');
    beginSearch(search.submitted, true);
    refreshRequest = search.request;
  } else if (canBrowse() && native) {
    for (const id of catalog.keys()) if (id !== route.id) catalog.delete(id);
    showRefresh('Refreshing from YouTube Music…');
    requestCatalog('', true);
  } else {
    showRefresh('');
    notify('Nothing to refresh on this screen.');
  }
}

content.addEventListener('touchstart', event => {
  const touch = event.touches[0];
  pullStart = content.scrollTop <= 1 && event.touches.length === 1
    ? { x: touch.clientX, y: touch.clientY, distance: 0 } : null;
}, { passive: true });
content.addEventListener('touchmove', event => {
  if (!pullStart || refreshRequest !== null || event.touches.length !== 1) return;
  const touch = event.touches[0];
  const distance = touch.clientY - pullStart.y;
  if (Math.abs(touch.clientX - pullStart.x) > Math.max(16, distance * .7) || distance < -12 || content.scrollTop > 1) {
    pullStart = null;
    showRefresh('');
    return;
  }
  pullStart.distance = distance;
  showRefresh(distance < 20 ? '' : distance >= 68 ? 'Release to refresh' : 'Pull down to refresh');
}, { passive: true });
content.addEventListener('touchend', () => {
  const shouldRefresh = pullStart?.distance >= 68 && refreshRequest === null;
  pullStart = null;
  if (shouldRefresh) refreshScreen();
  else if (refreshRequest === null) showRefresh('');
}, { passive: true });
content.addEventListener('touchcancel', () => {
  pullStart = null;
  if (refreshRequest === null) showRefresh('');
}, { passive: true });

window.melodixEvent = (event, data) => {
  if (event === 'feedback') {
    feedbackPending = false;
    feedbackStatus = data ? 'Feedback sent. Thank you!' : 'Couldn’t send feedback. Please try again.';
    if (data) feedbackDraft = '';
    if (sheet.open && dialogType === 'feedback') renderSheet();
    return;
  }
  switch (event) {
    case 'account': {
      if (data.revision === accountRevision) return;
      const wasConnected = connected;
      accountRevision = data.revision;
      connected = data.connected;
      catalog.clear();
      pendingCatalog = null;
      refreshRequest = null;
      showRefresh('');
      byId('account-label').textContent = connected ? 'Connected' : 'Connect';
      byId('account').classList.toggle('connected', connected);
      if (connected && data.returnHome) navigate(pages.home);
      else if (!connected && wasConnected && route.type === 'collection') navigate(pages.library);
      else {
        render();
        if (canBrowse()) requestCatalog();
      }
      break;
    }
    case 'importedPlaylist': {
      if (data.request !== importRequest || !sheet.open || dialogType !== 'import') return;
      if (data.tracks?.length) choosePlaylist(data.tracks, route.title);
      else playlistDialog(route.title).append(status(data.error || 'No playable songs in this playlist.'));
      break;
    }
    case 'songLiked': {
      if (data.ok) {
        catalog.delete('VLLM');
        if (route.id === 'VLLM') requestCatalog();
      }
      const result = data.ok ? 'Saved to Liked music.' : 'Couldn’t like this song. Check your connection and account.';
      if (sheet.open && dialogType === 'like-' + data.id) playlistDialog('Liked music').append(status(result));
      else notify(result);
      break;
    }
    case 'playlistLoading': {
      const previous = loadingPlaylist;
      loadingPlaylist = data;
      if (route.id && (route.id === previous || route.id === data)) render();
      break;
    }
    case 'suggestions': {
      if (!suggestionRequest || data.request !== suggestionRequest || route.type !== 'search') return;
      const suggestions = byId('search-suggestions');
      suggestions.replaceChildren();
      for (const term of data.items) {
        suggestions.append(button(term, 'btn button-glass suggestion', () => {
          const input = byId('search-query');
          input.value = term;
          input.blur();
          beginSearch(term);
        }));
      }
      break;
    }
    case 'search':
      if (data.request !== search.request) return;
      Object.assign(search, { items: data.items ?? search.items, loading: false, error: data.error });
      finishRefresh(data.request);
      if (route.type === 'search') renderSearchResults();
      break;
    case 'catalog': {
      if (data.request !== pendingCatalog?.request) return;
      const { id, cursor } = pendingCatalog;
      pendingCatalog = null;
      finishRefresh(data.request);
      const state = catalog.get(id);
      if (!state) return;
      state.loading = false;
      if (data.error) {
        state.error = data.error;
        state.failedCursor = cursor;
      } else {
        state.sections = cursor ? mergeSections(state.sections, data.page.sections) : data.page.sections;
        state.received = true;
        if (!cursor) state.cursors.clear();
        else state.cursors.add(cursor);
        state.cover = data.page.cover || (cursor ? state.cover : '');
        state.continuation = state.cursors.has(data.page.continuation) ? '' : data.page.continuation;
      }
      if (route.id === id) {
        if (route.type === 'search') renderSearchResults();
        else render();
      }
      break;
    }
    case 'timer':
      sleepRemaining = data;
      byId('sleep').classList.toggle('enabled', data !== 0);
      if (byId('timer-description')) byId('timer-description').textContent = timerDescription();
      break;
    case 'recent':
      recentTracks = JSON.parse(data);
      if (route.type === 'home') render();
      break;
    case 'backup':
      restoreLists(data);
      break;
    case 'playback':
      playback = data;
      renderPlayback();
      break;
    case 'position':
      timeline = data;
      renderPosition();
      break;
    case 'notice':
      notify(data);
      break;
  }
};

window.melodixBack = back;
byId('brand').addEventListener('click', () => navigate(pages.home));
for (const control of document.querySelectorAll('[data-page]')) {
  control.addEventListener('click', () => {
    if (control.dataset.page === 'search') {
      clearSuggestions();
      search = { query: '', request: 0, loading: false, items: [] };
    }
    navigate(pages[control.dataset.page]);
  });
}
byId('account').addEventListener('click', () => connected ? showSheet('account') : native?.connect());
byId('now-playing').addEventListener('click', () => {
  if (!fullPlayer.open) fullPlayer.showModal();
});
byId('close-full-player').addEventListener('click', () => fullPlayer.close());
byId('song-menu').addEventListener('click', () => {
  const item = playback.queue[playback.current];
  if (!item) return;
  const body = playlistDialog(item.title);
  body.append(button('Add to device playlist', 'btn button-glass', () => choosePlaylist(item), 'music-note-list'),
    button(connected ? 'Like on YouTube Music' : 'Connect to like on YouTube Music', 'btn button-glass', () => {
      if (!connected) {
        sheet.close();
        native.connect();
        return;
      }
      dialogType = 'like-' + item.id;
      body.replaceChildren(status('Saving to Liked music…', { loading: true }));
      native.likeSong(item.id);
    }, 'hand-thumbs-up'));
});
byId('sleep').addEventListener('click', sleepMenu);
byId('full-queue').addEventListener('click', () => showSheet('queue'));
for (const [id, command] of [['full-play', 'toggle'], ['full-next', 'next'], ['full-shuffle', 'shuffle'], ['full-repeat', 'repeat']]) {
  byId(id).addEventListener('click', () => native?.control(command, 0));
}
byId('close-sheet').addEventListener('click', () => sheet.close());
sheet.addEventListener('close', () => { byId('save-queue')?.remove(); dialogType = null; });
byId('previous').addEventListener('click', () => native?.control('previous', 0));
byId('play').addEventListener('click', () => native?.control('toggle', 0));
byId('next').addEventListener('click', () => native?.control('next', 0));
const seeker = byId('seek');
seeker.addEventListener('pointerdown', () => { dragging = true; });
seeker.addEventListener('input', () => {
  describePosition(seeker, Number(seeker.value) * timeline.duration / 1000);
});
seeker.addEventListener('change', () => {
  native?.control('seek', Math.round(Number(seeker.value) * timeline.duration / 1000));
  dragging = false;
});
seeker.addEventListener('pointerup', () => { dragging = false; });
seeker.addEventListener('pointercancel', () => { dragging = false; });
render();
renderPlayback();
native?.ready();
