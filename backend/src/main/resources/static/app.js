'use strict';

/*
 * The whole web page works like this:
 *   1. "state" holds everything the page knows.
 *   2. draw() turns the state into HTML.
 *   3. A click calls the backend, changes the state, and calls draw() again.
 */

// ---------- small helpers ----------

const $ = id => document.getElementById(id);

/** Turns < into &#60; and so on. Without this, text on a card could become part of the page. */
const esc = text => String(text ?? '').replace(/[&<>"']/g, c => `&#${c.charCodeAt(0)};`);

const count = (number, word) => `${number} ${word}${number === 1 ? '' : 's'}`;

/** The browser remembers a few things, for example the login. Private windows can refuse that. */
const memory = {
  get(key) { try { return localStorage.getItem(key); } catch { return null; } },
  set(key, value) {
    try { value == null ? localStorage.removeItem(key) : localStorage.setItem(key, value); } catch { /* not important */ }
  }
};

const LANGUAGES = { de: 'German', en: 'English', ar: 'Arabic', es: 'Spanish', fr: 'French', it: 'Italian', tr: 'Turkish' };

const TABS = {
  check: { title: 'To check', status: 'NEW,GENERATING,GENERATED,PENDING_REVIEW,FAILED' },
  approved: { title: 'Ready for Anki', status: 'APPROVED' },
  sent: { title: 'In Anki', status: 'PUSHED' },
  rejected: { title: 'Rejected', status: 'REJECTED' }
};

// ---------- what the page knows ----------

const state = {
  decks: [],          // the decks of this app
  ankiDecks: null,    // the names of all decks in Anki, or null if Anki is closed
  deckId: Number(memory.get('deck')) || null,
  tab: 'check',
  cards: [],
  pages: 1,           // how many pages of 100 cards are on the screen
  totals: {},         // how many cards each tab has
  loaded: false,
  sending: false,
  open: new Map()     // card id -> { panel: 'edit' or 'ask', the typed text, busy: a message }
};

const deck = () => state.decks.find(d => d.id === state.deckId);
const cardWith = id => state.cards.find(card => card.id === id);
const inProgress = card => ['NEW', 'GENERATING', 'GENERATED'].includes(card.status);
const isComplete = card => card.status === 'PENDING_REVIEW' && !card.problem && !!card.meaning && !!card.exampleSentence;
const busy = card => state.open.get(card.id)?.busy;

// ---------- talking to the backend ----------

class ApiError extends Error {
  constructor(status, message) {
    super(message);
    this.status = status;
  }
}

async function api(method, path, body, headers = {}) {
  const token = memory.get('token');
  let response;
  try {
    response = await fetch('/api' + path, {
      method,
      headers: {
        ...(token && { Authorization: 'Bearer ' + token }),
        ...(body && { 'Content-Type': 'application/json' }),
        ...headers
      },
      body: body && JSON.stringify(body)
    });
  } catch {
    throw new ApiError(0, 'The backend does not answer. Is it running in IntelliJ?');
  }
  const answer = await response.json().catch(() => null);
  if (response.ok) {
    return answer;
  }
  if (response.status === 401 && token) {
    memory.set('token', null);
    showLogin('Please log in again.');
  }
  const details = answer?.errors?.map(e => `${e.field} ${e.message}`).join('. ');
  throw new ApiError(response.status, details || answer?.detail || 'Something went wrong. Please try again.');
}

/**
 * Sends the same key again if the same request is repeated after an error. The backend then knows that it is
 * the same request and does not do the work twice.
 */
const requestKeys = new Map();
async function apiOnce(path, body) {
  const request = path + JSON.stringify(body ?? null);
  if (!requestKeys.has(request)) {
    requestKeys.set(request, Date.now() + '-' + Math.random().toString(36).slice(2));
  }
  try {
    const answer = await api('POST', path, body, { 'Idempotency-Key': requestKeys.get(request) });
    requestKeys.delete(request);
    return answer;
  } catch (error) {
    if (error.status) {
      requestKeys.delete(request); // The backend has answered, so the next try is a new request.
    }
    throw error;
  }
}

let newestLoad = 0;

/** Loads the cards of the open tab, and the number of cards in the other tabs. */
async function loadCards() {
  const load = ++newestLoad;
  const { deckId, tab, pages } = state;
  if (!deckId) {
    return;
  }
  const page = (status, number, size) =>
    api('GET', `/cards?deckId=${deckId}&status=${status}&page=${number}&size=${size}`);
  const totals = {};
  const cards = new Map();
  await Promise.all(Object.keys(TABS).map(async name => {
    const first = await page(TABS[name].status, 0, name === tab ? 100 : 1);
    totals[name] = first.totalItems;
    if (name === tab) {
      const more = await Promise.all(Array.from({ length: pages - 1 }, (_, i) => page(TABS[name].status, i + 1, 100)));
      [first, ...more].flatMap(p => p.items).forEach(card => cards.set(card.id, card));
    }
  }));
  // A newer load has started, or the user has clicked something else. This answer is too old then.
  if (load === newestLoad) {
    Object.assign(state, { cards: [...cards.values()], totals, loaded: true });
    draw();
  }
}

async function loadDecks() {
  const [decks, ankiDecks] = await Promise.all([
    api('GET', '/decks'),
    api('GET', '/anki/decks').catch(error => {
      if (error.status === 401) throw error;
      return null; // Anki is closed. The rest of the page still works.
    })
  ]);
  state.decks = decks;
  state.ankiDecks = ankiDecks;
  if (!deck()) {
    chooseDeck((decks.find(d => d.ankiDeck) ?? decks[0])?.id ?? null);
  }
  draw();
}

function chooseDeck(id) {
  state.deckId = id;
  memory.set('deck', id);
  showTab('check');
  $('message').hidden = $('result').hidden = true;
}

function showTab(tab) {
  Object.assign(state, { tab, cards: [], pages: 1, loaded: false });
}

/** Asks for news: often while cards are being made, and rarely when nothing happens. */
let nextLook;
let lastDeckLook = 0;
function lookAgainLater() {
  clearTimeout(nextLook);
  nextLook = setTimeout(async () => {
    if (memory.get('token') && !document.hidden) {
      try {
        if (Date.now() - lastDeckLook > 20000) {
          lastDeckLook = Date.now();
          await loadDecks();
        }
        await loadCards();
      } catch { /* The next look comes soon. Only clicks show an error. */ }
    }
    lookAgainLater();
  }, state.cards.some(inProgress) ? 2000 : 10000);
}
document.addEventListener('visibilitychange', () => {
  if (!document.hidden && memory.get('token')) {
    lastDeckLook = Date.now();
    loadDecks().then(loadCards).catch(() => {});
  }
});

// ---------- drawing ----------

/** Only touches the page if something is different. So an open list does not close while you use it. */
const drawn = new Map();
function put(id, html) {
  if (drawn.get(id) !== html) {
    drawn.set(id, html);
    $(id).innerHTML = html;
  }
}

function draw() {
  // Drawing replaces the input fields. Afterwards, the cursor goes back to where it was.
  const active = document.activeElement;
  const { id: activeId, selectionStart, selectionEnd } = active ?? {};

  drawDecks();
  put('anki', state.ankiDecks ? '<i class="dot"></i>Anki is open' : '<i class="dot off"></i>Anki is closed');
  put('tabs', Object.entries(TABS).map(([name, tab]) =>
    `<button id="tab-${name}" data-tab="${name}" aria-pressed="${name === state.tab}">${tab.title} <b>${state.totals[name] ?? 0}</b></button>`).join(''));
  put('head', head());
  put('list', list());

  if (activeId && document.activeElement?.id !== activeId) {
    const again = $(activeId);
    again?.focus({ preventScroll: true });
    if (selectionStart != null && again?.setSelectionRange) {
      again.setSelectionRange(selectionStart, selectionEnd);
    }
  }
}

function drawDecks() {
  const name = d => {
    if (!d.ankiDeck) return `${d.name} (not connected to Anki)`;
    const twice = state.decks.filter(other => other.ankiDeck === d.ankiDeck).length > 1;
    return twice ? `${d.ankiDeck} (${d.name}, ${d.level})` : d.ankiDeck;
  };
  const used = state.decks.map(d => d.ankiDeck);
  const unused = (state.ankiDecks ?? []).filter(d => !used.includes(d));
  put('deck', (deck() ? '' : '<option value="" disabled>Choose a deck</option>')
    + state.decks.map(d => `<option value="id:${d.id}">${esc(name(d))}</option>`).join('')
    + (unused.length ? `<optgroup label="Other decks in Anki">${unused.map(d => `<option value="anki:${esc(d)}">${esc(d)}</option>`).join('')}</optgroup>` : '')
    + '<option value="new:">+ New deck</option>');
  $('deck').value = deck() ? 'id:' + state.deckId : '';
  $('words').lang = deck()?.learningLanguage ?? '';
}

function head() {
  const total = state.totals[state.tab];
  if (!deck() || !state.loaded || !total) {
    return '';
  }
  const target = esc(deck().ankiDeck);
  switch (state.tab) {
    case 'check': {
      const complete = state.cards.filter(card => isComplete(card) && !busy(card)).length;
      const missing = state.cards.filter(card => card.status === 'FAILED' || card.problem === 'NO_AUDIO').length;
      return `<p>${count(complete, 'card')} ${complete === 1 ? 'is' : 'are'} complete.</p><div class="row">`
        + (missing > 1 ? '<button id="retryAll">Try all failed cards again</button>' : '')
        + `<button class="main" id="approveAll" ${complete ? '' : 'disabled'}>Approve ${count(complete, 'complete card')}</button></div>`;
    }
    case 'approved':
      return deck().ankiDeck
        ? `<p>These cards go to “${target}”.</p><button class="main" id="send" ${state.sending ? 'disabled' : ''}>${state.sending ? 'Sending' : `Send ${count(total, 'card')} to Anki`}</button>`
        : '<p>This deck is not connected to Anki yet.</p><button class="main" id="connect">Choose a deck in Anki</button>';
    case 'sent':
      return '<p>To change or delete these cards, use Anki itself.</p>';
    default:
      return '<p>These cards do not go to Anki.</p>';
  }
}

function list() {
  const empty = (title, text) => `<div class="empty"><h2>${title}</h2><p>${text}</p></div>`;
  if (!deck()) {
    return state.ankiDecks || state.decks.length
      ? empty('Choose a deck', 'Your decks from Anki are in the list. The new cards go there.')
      : empty('Open Anki', 'Then you can choose one of your decks here.');
  }
  if (!state.loaded) {
    return '';
  }
  if (!state.cards.length) {
    return {
      check: () => empty('Nothing to check', state.totals.approved
        ? 'Your approved cards are waiting in “Ready for Anki”.' : 'Write some words and click “Make cards”.'),
      approved: () => empty('No cards are waiting', 'Approve a card, and it appears here.'),
      sent: () => empty('Nothing sent yet', 'Cards that you send to Anki appear here.'),
      rejected: () => empty('No rejected cards', 'You can bring a rejected card back at any time.')
    }[state.tab]();
  }
  const more = state.totals[state.tab] > state.cards.length ? '<button id="more">Show more cards</button>' : '';
  return state.cards.map(drawCard).join('') + more;
}

const SPEAKER = '<svg viewBox="0 0 20 20" aria-hidden="true"><path d="M3 7v6h4l5 4V3L7 7zM14 6.5a5 5 0 0 1 0 7l1.2 1.2a6.7 6.7 0 0 0 0-9.4z"/></svg>';

/** A button of one card. The click handler at the end of this file reads data-do and data-card. */
const button = (card, action, label, style = '') =>
  `<button id="${action}-${card.id}" data-do="${action}" data-card="${card.id}" class="${style}" ${busy(card) ? 'disabled' : ''}>${label}</button>`;

const player = (card, action, url, what) => url
  ? `<button class="play" id="${action}-${card.id}" data-do="${action}" data-card="${card.id}" aria-label="Listen to the ${what}">${SPEAKER}</button>` : '';

/** "das Haus, die Häuser" becomes a colored article, the word and the plural. */
function title(card) {
  const [, article, noun, rest] = /^(der|die|das) ([^,;]+)(?:[,;]\s*(.*))?$/s.exec(card.notes ?? '') ?? [];
  const word = card.word.replace(/^(der|die|das)\s+/i, '');
  return deck().learningLanguage === 'de' && noun?.trim() === word
    ? { word: `<span class="${article}">${article}</span> ${esc(word)}`, more: rest }
    : { word: esc(card.word), more: card.notes };
}

function drawCard(card) {
  const language = esc(deck().learningLanguage);
  const plain = (note, buttons) => `<article class="card">
      <div class="top"><h2 lang="${language}">${esc(card.word)}</h2></div>
      <div class="body"><p class="note">${note}</p></div>
      <div class="acts">${buttons}<span class="gap"></span>${button(card, 'reject', 'Reject')}</div>${panel(card)}</article>`;

  if (inProgress(card)) {
    return `<article class="card wait"><div class="top"><h2 lang="${language}">${esc(card.word)}</h2>
      <span class="more">The card is being made</span></div><div class="bar"></div></article>`;
  }
  if (card.status === 'FAILED') {
    const time = card.nextRetryAt
      && new Date(card.nextRetryAt).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' });
    const reason = (card.failureReason ?? 'It did not work').replace(/\.?$/, '.');
    return plain(esc(reason) + (time ? ` The app tries again at ${time}.` : ''),
      button(card, 'retry', 'Try now', 'main') + button(card, 'edit', 'Write it myself'));
  }
  if (card.status === 'PENDING_REVIEW' && card.problem === 'UNKNOWN_WORD') {
    return card.suggestion
      ? plain(`This word does not seem to exist. Did you mean <b lang="${language}">${esc(card.suggestion)}</b>?`,
        button(card, 'accept', `Use “${esc(card.suggestion)}”`, 'main') + button(card, 'edit', 'Write it myself'))
      : plain('This word does not seem to exist.', button(card, 'edit', 'Write it myself', 'main'));
  }
  if (card.status === 'PENDING_REVIEW' && !(card.meaning && card.exampleSentence)) {
    return plain('The meaning or the sentence is missing.',
      button(card, 'retry', 'Let the AI write it', 'main') + button(card, 'edit', 'Write it myself'));
  }

  const { word, more } = title(card);
  const checking = card.status === 'PENDING_REVIEW';
  const buttons = checking
    ? button(card, 'approve', 'Approve', 'main')
      + (card.problem === 'NO_AUDIO' ? button(card, 'retry', 'Make the sound again') : '')
      + button(card, 'edit', 'Edit')
      + button(card, 'ask', 'Change with AI')
      + (card.canUndo ? button(card, 'undo', 'Undo change') : '')
      + '<span class="gap"></span>' + button(card, 'reject', 'Reject')
    : card.status === 'PUSHED' ? ''
      : button(card, 'reopen', card.status === 'APPROVED' ? 'Back to checking' : 'Check it again');
  return `<article class="card">
    <div class="top">${player(card, 'playWord', card.wordAudioUrl, 'word')}<h2 lang="${language}">${word}</h2>
      <span class="more" lang="${language}">${esc(more)}</span></div>
    <div class="body"><p class="mean">${esc(card.meaning)}</p>
      <div class="sent">${player(card, 'playSentence', card.sentenceAudioUrl, 'sentence')}<p lang="${language}">${esc(card.exampleSentence)}</p></div>
      ${checking && card.problem === 'NO_AUDIO' ? '<p class="note">Some sound is missing.</p>' : ''}
      ${busy(card) ? `<p class="small">${busy(card)}</p><div class="bar"></div>` : ''}</div>
    ${buttons ? `<div class="acts">${buttons}</div>` : ''}${checking ? panel(card) : ''}</article>`;
}

const IDEAS = ['Easier sentence', 'Shorter sentence', 'Another sentence'];

/** The part under a card for editing it or for asking the AI. */
function panel(card) {
  const open = state.open.get(card.id);
  if (!open?.panel || open.busy) {
    return '';
  }
  const field = name => `id="${name}-${card.id}" data-card="${card.id}" data-field="${name}"`;
  if (open.panel === 'edit') {
    return `<div class="panel">
      <label>Meaning<input ${field('meaning')} maxlength="500" value="${esc(open.meaning)}"></label>
      <label>Example sentence<textarea ${field('exampleSentence')} rows="2" maxlength="1000">${esc(open.exampleSentence)}</textarea></label>
      <div class="two"><label>Type of word<input ${field('wordType')} maxlength="30" value="${esc(open.wordType)}"></label>
        <label>Article, plural, notes<input ${field('notes')} maxlength="1000" value="${esc(open.notes)}"></label></div>
      <div class="row">${button(card, 'save', 'Save', 'main')}${button(card, 'close', 'Cancel')}
        <span class="small">A new sentence gets new sound automatically.</span></div></div>`;
  }
  return `<div class="panel"><label for="request-${card.id}">What should the AI change?</label>
    <div class="row">${IDEAS.map((idea, i) => `<button id="idea${i}-${card.id}" data-do="idea" data-card="${card.id}">${idea}</button>`).join('')}</div>
    <div class="row"><input ${field('request')} maxlength="300" placeholder="For example: a sentence about school" value="${esc(open.request)}">
      ${button(card, 'askAi', 'Change it', 'main')}${button(card, 'close', 'Cancel')}</div>
    <p class="small">The AI can change this card ${count(card.aiChangesLeft, 'more time')}.</p></div>`;
}

let toastTimer;
function toast(text, undo) {
  clearTimeout(toastTimer);
  $('toast').innerHTML = `<span>${esc(text)}</span><button>${undo ? 'Undo' : 'Close'}</button>`;
  $('toast').hidden = false;
  $('toast').querySelector('button').onclick = () => {
    $('toast').hidden = true;
    undo?.();
  };
  toastTimer = setTimeout(() => { $('toast').hidden = true; }, 8000);
}

// ---------- what the buttons on a card do ----------

/** Shows a message on the card, waits for the backend, and then loads the cards again. */
async function work(card, message, request) {
  const before = state.open.get(card.id);
  if (before?.busy) {
    return false;
  }
  state.open.set(card.id, { ...before, busy: message });
  draw();
  try {
    await request();
    state.open.delete(card.id);
    return true;
  } catch (error) {
    // The typed text comes back, so nothing is lost.
    before ? state.open.set(card.id, before) : state.open.delete(card.id);
    toast(error.message);
    return false;
  } finally {
    await loadCards().catch(() => {});
    draw();
    lookAgainLater();
  }
}

const post = (card, action, body) => api('POST', `/cards/${card.id}/${action}`, body);
const reopen = card => work(card, 'One moment', () => post(card, 'reopen'));

async function decide(card, action, text) {
  if (await work(card, 'One moment', () => post(card, action))) {
    toast(`“${card.word}” ${text}`, () => reopen(card));
  }
}

let sound;
/** Links to a sound work for one hour. If the page was open for longer, it gets a new link first. */
async function play(card, field) {
  sound?.pause();
  const start = url => {
    // Only the path. The page must not load anything from another address.
    sound = new Audio(new URL(url, location.href).pathname);
    return sound.play();
  };
  try {
    await start(card[field]);
  } catch (error) {
    if (error.name === 'AbortError') {
      return; // The user has clicked another sound.
    }
    try {
      Object.assign(card, await api('GET', `/cards/${card.id}`));
      await start(card[field]);
    } catch {
      toast('The sound cannot be played.');
    }
  }
}

function togglePanel(card, panelName, texts, firstField) {
  if (state.open.get(card.id)?.panel === panelName) {
    state.open.delete(card.id);
    return draw();
  }
  state.open.set(card.id, { panel: panelName, ...texts });
  draw();
  $(`${firstField}-${card.id}`).focus();
}

const cardActions = {
  playWord: card => play(card, 'wordAudioUrl'),
  playSentence: card => play(card, 'sentenceAudioUrl'),
  approve: card => decide(card, 'approve', 'is ready for Anki.'),
  reject: card => decide(card, 'reject', 'is rejected.'),
  reopen,
  retry: card => work(card, 'One moment', () => post(card, 'retry')),
  accept: card => work(card, 'One moment', () => post(card, 'accept-suggestion')),
  undo: card => work(card, 'One moment', () => post(card, 'undo')),
  close: card => { state.open.delete(card.id); draw(); },
  edit: card => togglePanel(card, 'edit', {
    version: card.version, meaning: card.meaning, exampleSentence: card.exampleSentence,
    wordType: card.wordType, notes: card.notes
  }, 'meaning'),
  ask: card => togglePanel(card, 'ask', { request: '' }, 'request'),

  async save(card) {
    const { version, meaning, exampleSentence, wordType, notes } = state.open.get(card.id);
    if (!meaning?.trim() || !exampleSentence?.trim()) {
      return toast('A card needs a meaning and a sentence.');
    }
    const texts = { meaning, exampleSentence, wordType: wordType ?? '', notes: notes ?? '' };
    if (await work(card, 'Saving', () => api('PATCH', `/cards/${card.id}`, { version, ...texts }))) {
      return toast('Saved.');
    }
    // If somebody else has changed the card, a second click on Save is a clear decision to replace it.
    const open = state.open.get(card.id);
    const newest = cardWith(card.id)?.version ?? version;
    if (open?.panel && newest !== version) {
      open.version = newest;
      toast('This card was changed somewhere else. Click Save again to use your text.');
    }
  },

  async askAi(card) {
    const request = state.open.get(card.id).request.trim();
    if (!request) {
      return $(`request-${card.id}`).focus();
    }
    if (await work(card, 'The AI is changing the card', () => post(card, 'ask-ai', { request }))) {
      toast(`The AI has changed “${card.word}”.`, () => cardActions.undo(card));
    }
  },
  idea(card, clicked) {
    state.open.get(card.id).request = clicked.textContent;
    return cardActions.askAi(card);
  }
};

// ---------- the other buttons ----------

const pageActions = {
  async approveAll() {
    // The ids of the cards on the screen. A card that got ready a second ago is not approved unseen.
    const cards = state.cards.filter(card => isComplete(card) && !busy(card));
    const { approved } = await api('POST', `/decks/${state.deckId}/approve-all`, { cardIds: cards.map(card => card.id) });
    cards.forEach(card => state.open.delete(card.id));
    await loadCards();
    toast(`${count(approved, 'card')} approved.`, async () => {
      for (const card of cards) {
        await post(card, 'reopen').catch(() => {});
      }
      loadCards().catch(() => {});
    });
  },

  async retryAll() {
    const { retried } = await api('POST', `/decks/${state.deckId}/retry-all`);
    toast(`${count(retried, 'card')} ${retried === 1 ? 'is' : 'are'} being made again.`);
    await loadCards();
  },

  async send() {
    state.sending = true;
    draw();
    try {
      const { ankiDeck, sent, notSent } = await apiOnce(`/decks/${state.deckId}/send-to-anki`);
      $('message').hidden = !notSent.length;
      $('message').innerHTML = `<b>${count(notSent.length, 'card')} could not be sent:</b><ul>`
        + notSent.map(card => `<li><b>${esc(card.word)}</b>: ${esc(card.reason)}</li>`).join('') + '</ul>';
      if (sent && !notSent.length) {
        showTab('sent');
      }
      toast(`${count(sent, 'card')} ${sent === 1 ? 'is' : 'are'} in “${ankiDeck}” now.`);
    } finally {
      state.sending = false;
      await loadCards().catch(() => {});
      draw();
    }
  },

  connect() {
    if (!state.ankiDecks) {
      return toast('Open Anki first, so that you can choose a deck.');
    }
    $('connectDeck').innerHTML = state.ankiDecks.map(name => `<option>${esc(name)}</option>`).join('');
    $('connectError').hidden = true;
    $('connectDialog').showModal();
  },

  more() {
    state.pages++;
    return loadCards();
  },

  logout() {
    memory.set('token', null);
    memory.set('words', null);
    memory.set('deck', null);
    location.reload();
  },

  async make() {
    const words = [...new Set($('words').value.split('\n').map(word => word.trim()).filter(Boolean))];
    if (!words.length) {
      return $('words').focus();
    }
    if (!deck()) {
      return toast('Choose a deck first.');
    }
    if (words.length > 100) {
      return toast(`Please add at most 100 words at once. These are ${words.length}.`);
    }
    const tooLong = words.find(word => word.length > 100);
    if (tooLong) {
      return toast(`This line is too long: “${tooLong.slice(0, 40)}…”`);
    }
    $('make').disabled = true;
    $('make').textContent = 'One moment';
    try {
      const answer = await apiOnce('/batches', { deckId: state.deckId, words });
      $('words').value = '';
      memory.set('words', null);
      showTab('check');
      showResult(answer);
      await loadCards();
      if (matchMedia('(max-width: 820px)').matches) {
        $('tabs').scrollIntoView();
      }
    } finally {
      $('make').disabled = false;
      $('make').textContent = 'Make cards';
    }
  }
};

function showResult({ createdCards, skippedWords, alreadyInAnki, ankiChecked }) {
  const lines = [
    ...alreadyInAnki.map(found => `<b>${esc(found.word)}</b>: Anki has “${esc(found.ankiWord)}”${found.ankiDeck ? ` in ${esc(found.ankiDeck)}` : ''}`),
    ...skippedWords.map(word => `<b>${esc(word)}</b>: you have this card already`)
  ];
  $('result').innerHTML = (createdCards
    ? `<b>${count(createdCards, 'new card')}</b> ${createdCards === 1 ? 'is' : 'are'} being made.` : '<b>No new cards.</b>')
    + (lines.length ? `<ul>${lines.map(line => `<li>${line}</li>`).join('')}</ul>` : '')
    + (ankiChecked ? '' : '<p>Anki is closed, so the app could not check which words are there. It checks again before it sends a card.</p>');
  $('result').hidden = false;
}

/** One place for all clicks. So buttons that are drawn later work too. */
document.addEventListener('click', async event => {
  const clicked = event.target.closest('button');
  if (!clicked) {
    return;
  }
  try {
    const { do: action, card: cardId, tab } = clicked.dataset;
    if (tab) {
      showTab(tab);
      $('message').hidden = true;
      draw();
      await loadCards();
    } else if (action) {
      const card = cardWith(Number(cardId));
      if (card) {
        await cardActions[action](card, clicked);
      }
    } else if (Object.hasOwn(pageActions, clicked.id)) {
      await pageActions[clicked.id]();
    } else {
      return;
    }
    lookAgainLater();
  } catch (error) {
    toast(error.message);
  }
});

// Typed text goes into the state. Otherwise, the next draw() would lose it.
document.addEventListener('input', ({ target }) => {
  const { field, card } = target.dataset;
  if (field) {
    state.open.get(Number(card))[field] = target.value;
  } else if (target.id === 'words') {
    memory.set('words', target.value);
  }
});

document.addEventListener('keydown', event => {
  if (event.key !== 'Enter') {
    return;
  }
  if (event.target.id === 'words' && event.ctrlKey) {
    $('make').click();
  } else if (event.target.dataset?.field === 'request') {
    $('askAi-' + event.target.dataset.card).click();
  }
});

// ---------- choosing and creating decks ----------

$('deck').onchange = async event => {
  const [, kind, value] = /^(id|anki|new):(.*)$/s.exec(event.target.value);
  if (kind === 'id') {
    chooseDeck(Number(value));
    draw();
    return loadCards().catch(error => toast(error.message));
  }
  draw(); // The list shows the current deck again until the dialog is finished.
  $('deckTitle').textContent = kind === 'anki' ? 'Use this deck for the first time' : 'New deck in Anki';
  $('deckName').value = value;
  $('deckName').readOnly = kind === 'anki';
  $('deckDialog').dataset.isNew = kind === 'new';
  $('deckError').hidden = true;
  $('deckDialog').showModal();
};

const showError = (id, error) => {
  $(id).textContent = error.message;
  $(id).hidden = false;
};

/** If creating works but connecting fails, the next try uses the same deck again. */
let halfFinished = null;

$('deckForm').onsubmit = async event => {
  event.preventDefault();
  const ankiDeck = $('deckName').value.trim();
  const wanted = {
    name: ankiDeck.slice(0, 100), learningLanguage: $('deckLearning').value,
    meaningLanguage: $('deckMeaning').value, level: $('deckLevel').value
  };
  $('deckSave').disabled = true;
  try {
    const existing = state.decks.find(d => d.ankiDeck?.toLowerCase() === ankiDeck.toLowerCase());
    let id = existing?.id;
    if (!existing) {
      const key = JSON.stringify(wanted);
      if (halfFinished?.key !== key) {
        halfFinished = { key, id: (await api('POST', '/decks', wanted)).id };
      }
      id = halfFinished.id;
      await api('PUT', `/decks/${id}/anki-deck`, { ankiDeck, createNew: $('deckDialog').dataset.isNew === 'true' });
      halfFinished = null;
    }
    await loadDecks();
    chooseDeck(id);
    draw();
    $('deckDialog').close();
    await loadCards();
    toast(existing ? `You already use “${ankiDeck}”.` : `You are using “${ankiDeck}” now.`);
  } catch (error) {
    showError('deckError', error);
  } finally {
    $('deckSave').disabled = false;
  }
};

$('connectForm').onsubmit = async event => {
  event.preventDefault();
  try {
    await api('PUT', `/decks/${state.deckId}/anki-deck`, { ankiDeck: $('connectDeck').value });
    $('connectDialog').close();
    await loadDecks();
  } catch (error) {
    showError('connectError', error);
  }
};
$('deckCancel').onclick = () => $('deckDialog').close();
$('connectCancel').onclick = () => $('connectDialog').close();

// ---------- login ----------

let creatingAccount = false;

function showLogin(message) {
  $('app').hidden = true;
  $('login').hidden = false;
  document.querySelectorAll('dialog[open]').forEach(dialog => dialog.close());
  $('loginError').hidden = !message;
  $('loginError').textContent = message ?? '';
}

$('switchLogin').onclick = () => {
  creatingAccount = !creatingAccount;
  $('loginButton').textContent = creatingAccount ? 'Create account' : 'Log in';
  $('switchLogin').textContent = creatingAccount ? 'I have an account' : 'Create an account';
  $('password').autocomplete = creatingAccount ? 'new-password' : 'current-password';
  $('password').minLength = creatingAccount ? 8 : 0;
  $('loginError').hidden = true;
};

$('loginForm').onsubmit = async event => {
  event.preventDefault();
  const account = { email: $('email').value.trim(), password: $('password').value };
  $('loginButton').disabled = true;
  try {
    if (creatingAccount) {
      await api('POST', '/auth/register', account);
      $('switchLogin').click(); // If the login fails now, the account exists already.
    }
    const { accessToken } = await api('POST', '/auth/login', account);
    memory.set('token', accessToken);
    $('password').value = '';
    await start();
  } catch (error) {
    showError('loginError', error);
  } finally {
    $('loginButton').disabled = false;
  }
};

async function start() {
  if (!memory.get('token')) {
    return showLogin();
  }
  $('login').hidden = true;
  $('app').hidden = false;
  $('words').value = memory.get('words') ?? '';
  draw();
  try {
    lastDeckLook = Date.now();
    await loadDecks();
    await loadCards();
  } catch (error) {
    toast(error.message);
  }
  lookAgainLater();
}

const languageOptions = chosen => Object.entries(LANGUAGES)
  .map(([code, name]) => `<option value="${code}" ${code === chosen ? 'selected' : ''}>${name}</option>`).join('');
$('deckLearning').innerHTML = languageOptions('de');
$('deckMeaning').innerHTML = languageOptions('en');
start();
