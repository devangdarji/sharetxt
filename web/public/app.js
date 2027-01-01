import { initializeApp } from "https://www.gstatic.com/firebasejs/11.1.0/firebase-app.js";
import {
  addDoc,
  collection,
  deleteDoc,
  doc,
  getFirestore,
  limit,
  onSnapshot,
  orderBy,
  query,
  serverTimestamp,
  updateDoc,
  writeBatch,
} from "https://www.gstatic.com/firebasejs/11.1.0/firebase-firestore.js";
import { firebaseConfig } from "./firebase-config.js";

const THEME_STORAGE_KEY = "sharenote_theme";
const DISPLAY_MODE_STORAGE_KEY = "sharenote_display_mode";
const THEMES = ["system", "amoled", "dark", "light"];
const THEME_LABELS = { system: "System", amoled: "AMOLED", dark: "Dark", light: "Light" };
const DISPLAY_MODES = ["preview", "compact", "full"];
const URL_REGEX = /((?:https?:\/\/|www\.)[^\s<>"']+)/gi;
const PHONE_REGEX = /(\+?\d[\d\s\-()]{5,}\d)/g;
const NUMBERED_LINE_REGEX = /^(\s*)(\d{1,3})\.\s+(.*)$/;
const EMPTY_NUMBERED_LINE_REGEX = /^(\s*)(\d{1,3})\.\s*$/;

const app = initializeApp(firebaseConfig);
const db = getFirestore(app);

const syncStatusEl = document.getElementById("sync-status");
const settingsBtn = document.getElementById("settings-btn");
const lockBtn = document.getElementById("lock-btn");
const themeBtn = document.getElementById("theme-btn");
const themeLabel = document.getElementById("theme-label");
const keyPanel = document.getElementById("key-panel");
const keyForm = document.getElementById("key-form");
const keyInput = document.getElementById("key-input");
const toggleKeyBtn = document.getElementById("toggle-key-btn");
const appMain = document.getElementById("app-main");
const settingsPanel = document.getElementById("settings-panel");
const settingsBackBtn = document.getElementById("settings-back-btn");
const themeSelect = document.getElementById("theme-select");
const displayModeSelect = document.getElementById("display-mode-select");
const settingsReorderBtn = document.getElementById("settings-reorder-btn");
const settingsReorderBadge = document.getElementById("settings-reorder-badge");
const settingsSyncValue = document.getElementById("settings-sync-value");
const statTotalNotes = document.getElementById("stat-total-notes");
const statSyncedNotes = document.getElementById("stat-synced-notes");
const statTotalChars = document.getElementById("stat-total-chars");
const settingsLogoutBtn = document.getElementById("settings-logout-btn");
const noteForm = document.getElementById("note-form");
const titleInput = document.getElementById("title-input");
const noteInput = document.getElementById("note-input");
const listBtn = document.getElementById("list-btn");
const saveBtn = document.getElementById("save-btn");
const searchInput = document.getElementById("search-input");
const reorderBtn = document.getElementById("reorder-btn");
const errorBanner = document.getElementById("error-banner");
const notesCount = document.getElementById("notes-count");
const notesList = document.getElementById("notes-list");
const emptyState = document.getElementById("empty-state");
const goTopBtn = document.getElementById("go-top-btn");
const toastEl = document.getElementById("toast");

let unsubscribe = null;
let currentWorkspaceId = "";
let allNotes = [];
const expandedNoteIds = new Set();
const openInfoIds = new Set();
let editingNoteId = null;
let isReordering = false;
let isSettingsOpen = false;
let currentThemePref = "system";
let currentDisplayMode = "preview";
let hasSnapshotError = false;
let toastTimer = null;
const darkMediaQuery = window.matchMedia("(prefers-color-scheme: dark)");

function initPreferences() {
  const savedTheme = localStorage.getItem(THEME_STORAGE_KEY);
  const initialTheme = THEMES.includes(savedTheme) ? savedTheme : "system";
  applyTheme(initialTheme);

  const savedDisplay = localStorage.getItem(DISPLAY_MODE_STORAGE_KEY);
  const initialDisplay = DISPLAY_MODES.includes(savedDisplay) ? savedDisplay : "preview";
  applyDisplayMode(initialDisplay);
}

function applyTheme(themePref) {
  currentThemePref = THEMES.includes(themePref) ? themePref : "system";
  localStorage.setItem(THEME_STORAGE_KEY, currentThemePref);
  const resolved = currentThemePref === "system"
    ? (darkMediaQuery.matches ? "dark" : "light")
    : currentThemePref;
  document.documentElement.setAttribute("data-theme", resolved);

  const next = THEMES[(THEMES.indexOf(currentThemePref) + 1) % THEMES.length];
  themeLabel.textContent = `Theme: ${THEME_LABELS[currentThemePref]}`;
  themeBtn.title = `Switch to ${THEME_LABELS[next]} theme`;
  if (themeSelect) {
    themeSelect.value = currentThemePref;
  }
}

function applyDisplayMode(mode) {
  currentDisplayMode = DISPLAY_MODES.includes(mode) ? mode : "preview";
  localStorage.setItem(DISPLAY_MODE_STORAGE_KEY, currentDisplayMode);
  if (displayModeSelect) {
    displayModeSelect.value = currentDisplayMode;
  }
  expandedNoteIds.clear();
  if (currentWorkspaceId) {
    renderNotes();
  }
}

function updateSettingsView() {
  if (!currentWorkspaceId) return;
  const totalCount = allNotes.length;
  const pendingCount = allNotes.filter((n) => n.pending).length;
  const syncedCount = totalCount - pendingCount;
  const totalChars = allNotes.reduce(
    (sum, n) => sum + (n.title ? n.title.length : 0) + (n.text ? n.text.length : 0),
    0
  );

  statTotalNotes.textContent = totalCount.toLocaleString();
  statSyncedNotes.textContent = pendingCount > 0
    ? `${syncedCount.toLocaleString()} (${pendingCount.toLocaleString()} pending)`
    : syncedCount.toLocaleString();
  statTotalChars.textContent = totalChars.toLocaleString();
  settingsReorderBadge.textContent = isReordering ? "Active" : "Open";

  if (!navigator.onLine) {
    settingsSyncValue.textContent = pendingCount > 0 ? `Offline (${pendingCount})` : "Offline";
  } else if (hasSnapshotError) {
    settingsSyncValue.textContent = "Error";
  } else if (pendingCount > 0) {
    settingsSyncValue.textContent = `${pendingCount} pending`;
  } else {
    settingsSyncValue.textContent = "Synced";
  }
}

function openSettings() {
  if (!currentWorkspaceId) return;
  isSettingsOpen = true;
  editingNoteId = null;
  updateSettingsView();
  appMain.classList.add("hidden");
  settingsPanel.classList.remove("hidden");
  goTopBtn.classList.add("hidden");
  window.scrollTo({ top: 0 });
}

function closeSettings() {
  isSettingsOpen = false;
  settingsPanel.classList.add("hidden");
  if (currentWorkspaceId) {
    appMain.classList.remove("hidden");
    renderNotes();
  }
}

function showToast(message) {
  clearTimeout(toastTimer);
  toastEl.textContent = message;
  toastEl.classList.remove("hidden");
  toastTimer = setTimeout(() => {
    toastEl.classList.add("hidden");
  }, 1800);
}

function setSyncStatus(text, variant = "idle") {
  syncStatusEl.textContent = text;
  syncStatusEl.className = `sync-text sync-text--${variant}`;
}

function updateSyncBanner() {
  if (!currentWorkspaceId) {
    setSyncStatus("Locked", "idle");
    return;
  }
  const hasPending = allNotes.some((n) => n.pending);
  if (!navigator.onLine) {
    setSyncStatus(
      hasPending
        ? "Offline · Will sync once online"
        : "Offline · Not synced",
      "pending"
    );
    return;
  }
  if (hasSnapshotError) {
    setSyncStatus("Not synced · Error", "error");
    return;
  }
  if (hasPending) {
    setSyncStatus("Syncing...", "pending");
    if (isSettingsOpen) updateSettingsView();
    return;
  }
  setSyncStatus("Synced", "synced");
  if (isSettingsOpen) updateSettingsView();
}

function showError(message) {
  if (!message) {
    errorBanner.classList.add("hidden");
    errorBanner.textContent = "";
    return;
  }
  errorBanner.textContent = message;
  errorBanner.classList.remove("hidden");
}

function lockWorkspace() {
  if (unsubscribe) {
    unsubscribe();
    unsubscribe = null;
  }
  currentWorkspaceId = "";
  allNotes = [];
  expandedNoteIds.clear();
  openInfoIds.clear();
  editingNoteId = null;
  isReordering = false;
  isSettingsOpen = false;
  reorderBtn.classList.remove("mini-btn--primary");
  reorderBtn.textContent = "Reorder";
  hasSnapshotError = false;
  goTopBtn.classList.add("hidden");
  keyInput.value = "";
  keyInput.type = "password";
  toggleKeyBtn.textContent = "Show";
  titleInput.value = "";
  noteInput.value = "";
  searchInput.value = "";
  notesCount.textContent = "0 notes";
  notesList.replaceChildren();
  emptyState.classList.add("hidden");
  showError("");
  appMain.classList.add("hidden");
  settingsPanel.classList.add("hidden");
  settingsBtn.classList.add("hidden");
  lockBtn.classList.add("hidden");
  keyPanel.classList.remove("hidden");
  updateSyncBanner();
  keyInput.focus();
}

function formatExactTimestamp(ts) {
  if (!ts || typeof ts.toDate !== "function") {
    return "Just now";
  }
  return ts.toDate().toLocaleString(undefined, {
    month: "short",
    day: "numeric",
    year: "numeric",
    hour: "numeric",
    minute: "2-digit",
  });
}

function noteSortKey(note) {
  if (typeof note.order === "number" && Number.isFinite(note.order)) {
    return note.order;
  }
  if (note.createdAt && typeof note.createdAt.toMillis === "function") {
    return note.createdAt.toMillis();
  }
  return Date.now();
}

function renderPlainWithPhones(container, segment) {
  let lastIndex = 0;
  PHONE_REGEX.lastIndex = 0;
  let match;

  while ((match = PHONE_REGEX.exec(segment)) !== null) {
    const start = match.index;
    const raw = match[1];
    const prevChar = start > 0 ? segment[start - 1] : "";
    const nextChar = start + raw.length < segment.length ? segment[start + raw.length] : "";

    if ((prevChar && /\w/.test(prevChar)) || (nextChar && /\w/.test(nextChar))) {
      continue;
    }

    const cleanDial = raw.replace(/[^\d+]/g, "");
    const digitCount = cleanDial.replace(/\D/g, "").length;
    if (digitCount < 7 || digitCount > 15) {
      continue;
    }

    if (start > lastIndex) {
      container.appendChild(document.createTextNode(segment.slice(lastIndex, start)));
    }

    const tel = document.createElement("a");
    tel.href = `tel:${cleanDial}`;
    tel.textContent = raw;
    container.appendChild(tel);

    lastIndex = start + raw.length;
  }

  if (lastIndex < segment.length) {
    container.appendChild(document.createTextNode(segment.slice(lastIndex)));
  }
}

function renderLinkifiedText(container, text) {
  let lastIndex = 0;
  URL_REGEX.lastIndex = 0;
  let match;

  while ((match = URL_REGEX.exec(text)) !== null) {
    if (match.index > lastIndex) {
      renderPlainWithPhones(container, text.slice(lastIndex, match.index));
    }

    let rawUrl = match[0];
    let trailing = "";
    while (/[),.!?;:]$/.test(rawUrl)) {
      trailing = rawUrl.slice(-1) + trailing;
      rawUrl = rawUrl.slice(0, -1);
    }

    const href = /^https?:\/\//i.test(rawUrl) ? rawUrl : `https://${rawUrl}`;
    const link = document.createElement("a");
    link.href = href;
    link.target = "_blank";
    link.rel = "noopener noreferrer";
    link.textContent = rawUrl;
    container.appendChild(link);

    if (trailing) {
      renderPlainWithPhones(container, trailing);
    }
    lastIndex = match.index + match[0].length;
  }

  if (lastIndex < text.length) {
    renderPlainWithPhones(container, text.slice(lastIndex));
  }
}

function renderNoteContent(container, text) {
  const lines = text.split("\n");
  let currentList = null;
  let plainLines = [];

  const flushPlain = () => {
    if (plainLines.length === 0) return;
    const p = document.createElement("p");
    p.className = "note-text";
    renderLinkifiedText(p, plainLines.join("\n"));
    container.appendChild(p);
    plainLines = [];
  };

  const flushList = () => {
    if (!currentList) return;
    container.appendChild(currentList);
    currentList = null;
  };

  lines.forEach((line) => {
    const match = NUMBERED_LINE_REGEX.exec(line);
    if (match) {
      flushPlain();
      const num = parseInt(match[2], 10);
      if (!currentList) {
        currentList = document.createElement("ol");
        currentList.className = "note-ol";
        currentList.start = num;
      }
      const li = document.createElement("li");
      li.value = num;
      renderLinkifiedText(li, match[3]);
      currentList.appendChild(li);
    } else {
      flushList();
      plainLines.push(line);
    }
  });

  flushList();
  flushPlain();
}

function handleNumberedEnter(textarea, e) {
  if (e.key !== "Enter" || e.ctrlKey || e.metaKey || e.shiftKey || e.altKey) {
    return;
  }
  const pos = textarea.selectionStart;
  if (pos !== textarea.selectionEnd) return;

  const value = textarea.value;
  const lineStart = value.lastIndexOf("\n", pos - 1) + 1;
  const lineEndIdx = value.indexOf("\n", pos);
  const lineEnd = lineEndIdx === -1 ? value.length : lineEndIdx;
  const currentLine = value.slice(lineStart, lineEnd);

  const emptyMatch = EMPTY_NUMBERED_LINE_REGEX.exec(currentLine);
  if (emptyMatch && pos === lineEnd) {
    e.preventDefault();
    textarea.value = value.slice(0, lineStart) + value.slice(lineEnd);
    textarea.selectionStart = textarea.selectionEnd = lineStart;
    return;
  }

  const itemMatch = NUMBERED_LINE_REGEX.exec(currentLine);
  if (itemMatch) {
    e.preventDefault();
    const indent = itemMatch[1];
    const nextNum = parseInt(itemMatch[2], 10) + 1;
    const insertion = `\n${indent}${nextNum}. `;
    textarea.value = value.slice(0, pos) + insertion + value.slice(pos);
    textarea.selectionStart = textarea.selectionEnd = pos + insertion.length;
  }
}

function insertNumberedStart(textarea) {
  const value = textarea.value;
  const pos = textarea.selectionStart ?? value.length;
  const lineStart = value.lastIndexOf("\n", pos - 1) + 1;
  const linePrefix = value.slice(lineStart, pos);

  if (linePrefix.trim().length === 0) {
    const prefix = "1. ";
    textarea.value = value.slice(0, pos) + prefix + value.slice(pos);
    textarea.selectionStart = textarea.selectionEnd = pos + prefix.length;
  } else {
    const lines = value.split("\n");
    const hasNumbers = lines.every((l) => !l.trim() || /^\d+\.\s/.test(l));
    if (!hasNumbers) {
      let n = 1;
      textarea.value = lines
        .map((l) => (l.trim() ? `${n++}. ${l}` : l))
        .join("\n");
    }
  }
  textarea.focus();
}

async function moveNoteToEdge(visibleList, index, toTop) {
  const note = visibleList[index];
  if (!note || !currentWorkspaceId || allNotes.length < 2) return;
  if (toTop && index === 0) return;
  if (!toTop && index === visibleList.length - 1) return;

  const orders = allNotes.map((n) => noteSortKey(n));
  const targetOrder = toTop ? Math.max(...orders) + 1 : Math.min(...orders) - 1;
  note.order = targetOrder;
  allNotes.sort((x, y) => noteSortKey(y) - noteSortKey(x));
  renderNotes();

  try {
    await updateDoc(doc(db, "workspaces", currentWorkspaceId, "notes", note.id), {
      order: targetOrder,
    });
  } catch (err) {
    showError(`Reorder failed: ${err.message}`);
  }
}

async function swapNotesOrder(visibleList, indexA, indexB) {
  const a = visibleList[indexA];
  const b = visibleList[indexB];
  if (!a || !b || !currentWorkspaceId) return;

  let orderA = noteSortKey(a);
  let orderB = noteSortKey(b);
  if (orderA === orderB) {
    if (indexA < indexB) {
      orderA += 1;
    } else {
      orderB += 1;
    }
  }

  const nextA = orderB;
  const nextB = orderA;
  a.order = nextA;
  b.order = nextB;
  allNotes.sort((x, y) => noteSortKey(y) - noteSortKey(x));
  renderNotes();

  try {
    const batch = writeBatch(db);
    batch.update(doc(db, "workspaces", currentWorkspaceId, "notes", a.id), { order: nextA });
    batch.update(doc(db, "workspaces", currentWorkspaceId, "notes", b.id), { order: nextB });
    await batch.commit();
  } catch (err) {
    showError(`Reorder failed: ${err.message}`);
  }
}

function createNoteElement(note, index, visibleList) {
  const article = document.createElement("article");
  article.className = "note-card";

  const head = document.createElement("div");
  head.className = "note-head";

  const leftGroup = document.createElement("div");
  leftGroup.className = "note-actions";

  const infoBtn = document.createElement("button");
  infoBtn.type = "button";
  infoBtn.className = "mini-btn";
  infoBtn.textContent = "i";
  infoBtn.title = "Created & edited timestamps";
  infoBtn.addEventListener("click", () => {
    if (openInfoIds.has(note.id)) {
      openInfoIds.delete(note.id);
    } else {
      openInfoIds.add(note.id);
    }
    renderNotes();
  });
  leftGroup.appendChild(infoBtn);

  if (note.pending) {
    const pendingTag = document.createElement("span");
    pendingTag.className = "note-time note-pending";
    pendingTag.textContent = "Pending sync";
    leftGroup.appendChild(pendingTag);
  }

  const actions = document.createElement("div");
  actions.className = "note-actions";

  const isEditing = editingNoteId === note.id;

  if (isReordering && !isEditing) {
    const topBtn = document.createElement("button");
    topBtn.type = "button";
    topBtn.className = "mini-btn";
    topBtn.textContent = "Top";
    topBtn.title = "Send to top";
    topBtn.disabled = index === 0;
    topBtn.addEventListener("click", () => moveNoteToEdge(visibleList, index, true));

    const upBtn = document.createElement("button");
    upBtn.type = "button";
    upBtn.className = "mini-btn";
    upBtn.textContent = "↑";
    upBtn.title = "Move up";
    upBtn.disabled = index === 0;
    upBtn.addEventListener("click", () => swapNotesOrder(visibleList, index, index - 1));

    const downBtn = document.createElement("button");
    downBtn.type = "button";
    downBtn.className = "mini-btn";
    downBtn.textContent = "↓";
    downBtn.title = "Move down";
    downBtn.disabled = index === visibleList.length - 1;
    downBtn.addEventListener("click", () => swapNotesOrder(visibleList, index, index + 1));

    const bottomBtn = document.createElement("button");
    bottomBtn.type = "button";
    bottomBtn.className = "mini-btn";
    bottomBtn.textContent = "Bottom";
    bottomBtn.title = "Send to bottom";
    bottomBtn.disabled = index === visibleList.length - 1;
    bottomBtn.addEventListener("click", () => moveNoteToEdge(visibleList, index, false));

    actions.appendChild(topBtn);
    actions.appendChild(upBtn);
    actions.appendChild(downBtn);
    actions.appendChild(bottomBtn);
  } else if (!isEditing) {
    const copyBtn = document.createElement("button");
    copyBtn.type = "button";
    copyBtn.className = "mini-btn";
    copyBtn.textContent = "Copy";
    copyBtn.addEventListener("click", async () => {
      const fullText = note.title ? `${note.title}\n${note.text}` : note.text;
      try {
        await navigator.clipboard.writeText(fullText);
        showToast("Copied to clipboard");
      } catch {
        showError("Clipboard permission denied.");
      }
    });

    const editBtn = document.createElement("button");
    editBtn.type = "button";
    editBtn.className = "mini-btn";
    editBtn.textContent = "Edit";
    editBtn.addEventListener("click", () => {
      editingNoteId = note.id;
      renderNotes();
    });

    const deleteBtn = document.createElement("button");
    deleteBtn.type = "button";
    deleteBtn.className = "mini-btn";
    deleteBtn.textContent = "Delete";
    let confirmTimer = null;
    let armed = false;

    deleteBtn.addEventListener("click", () => {
      if (!armed) {
        armed = true;
        deleteBtn.textContent = "Confirm?";
        deleteBtn.classList.add("mini-btn--danger");
        confirmTimer = setTimeout(() => {
          armed = false;
          deleteBtn.textContent = "Delete";
          deleteBtn.classList.remove("mini-btn--danger");
        }, 3000);
        return;
      }

      clearTimeout(confirmTimer);
      deleteBtn.disabled = true;
      deleteDoc(doc(db, "workspaces", currentWorkspaceId, "notes", note.id))
        .then(() => showToast("Note deleted"))
        .catch((err) => {
          showError(`Delete failed: ${err.message}`);
          deleteBtn.disabled = false;
        });
    });

    actions.appendChild(copyBtn);
    actions.appendChild(editBtn);
    actions.appendChild(deleteBtn);
  }

  head.appendChild(leftGroup);
  head.appendChild(actions);
  article.appendChild(head);

  if (openInfoIds.has(note.id)) {
    const infoBox = document.createElement("div");
    infoBox.className = "note-info";
    const createdStr = note.pending
      ? "Pending sync (will sync once online)"
      : formatExactTimestamp(note.createdAt);
    const editedStr = note.updatedAt
      ? formatExactTimestamp(note.updatedAt)
      : "Not edited";
    infoBox.textContent = `Created: ${createdStr} · Edited: ${editedStr}`;
    article.appendChild(infoBox);
  }

  if (isEditing) {
    const editBox = document.createElement("div");
    editBox.className = "edit-box";

    const editTitle = document.createElement("input");
    editTitle.type = "text";
    editTitle.className = "edit-title";
    editTitle.placeholder = "Title (optional)";
    editTitle.value = note.title;

    const editArea = document.createElement("textarea");
    editArea.className = "edit-textarea";
    editArea.placeholder = "Note text or link...";
    editArea.value = note.text;

    const commitEdit = () => {
      const nextTitle = editTitle.value.trim();
      const nextText = editArea.value.trim();
      if (!nextText && !nextTitle) {
        showToast("Note cannot be empty");
        return;
      }

      editingNoteId = null;
      updateDoc(doc(db, "workspaces", currentWorkspaceId, "notes", note.id), {
        title: nextTitle,
        text: nextText,
        updatedAt: serverTimestamp(),
      })
        .then(() => showToast(navigator.onLine ? "Updated" : "Updated offline · Will sync"))
        .catch((err) => showError(`Update failed: ${err.message}`));
    };

    const cancelEdit = () => {
      editingNoteId = null;
      renderNotes();
    };

    editTitle.addEventListener("keydown", (e) => {
      if (e.key === "Escape") {
        e.preventDefault();
        cancelEdit();
      }
    });

    editArea.addEventListener("keydown", (e) => {
      if ((e.ctrlKey || e.metaKey) && e.key === "Enter") {
        e.preventDefault();
        commitEdit();
        return;
      }
      if (e.key === "Escape") {
        e.preventDefault();
        cancelEdit();
        return;
      }
      handleNumberedEnter(editArea, e);
    });

    const editActions = document.createElement("div");
    editActions.className = "edit-actions";

    const editListBtn = document.createElement("button");
    editListBtn.type = "button";
    editListBtn.className = "mini-btn";
    editListBtn.textContent = "1. List";
    editListBtn.title = "Start numbered list";
    editListBtn.addEventListener("click", () => insertNumberedStart(editArea));

    const editActionsRight = document.createElement("div");
    editActionsRight.className = "edit-actions-right";

    const cancelBtn = document.createElement("button");
    cancelBtn.type = "button";
    cancelBtn.className = "mini-btn";
    cancelBtn.textContent = "Cancel";
    cancelBtn.addEventListener("click", cancelEdit);

    const updateBtn = document.createElement("button");
    updateBtn.type = "button";
    updateBtn.className = "mini-btn mini-btn--primary";
    updateBtn.textContent = "Save";
    updateBtn.addEventListener("click", commitEdit);

    editActionsRight.appendChild(cancelBtn);
    editActionsRight.appendChild(updateBtn);
    editActions.appendChild(editListBtn);
    editActions.appendChild(editActionsRight);
    editBox.appendChild(editTitle);
    editBox.appendChild(editArea);
    editBox.appendChild(editActions);
    article.appendChild(editBox);

    queueMicrotask(() => {
      editArea.focus();
      const len = editArea.value.length;
      editArea.setSelectionRange(len, len);
    });
    return article;
  }

  if (note.title) {
    const titleEl = document.createElement("h3");
    titleEl.className = "note-title";
    titleEl.textContent = note.title;
    article.appendChild(titleEl);
  }

  if (note.text) {
    const hasTitle = Boolean(note.title);
    const isExpanded = expandedNoteIds.has(note.id);
    let isCollapsible = false;

    if (currentDisplayMode === "full") {
      isCollapsible = false;
    } else if (currentDisplayMode === "compact") {
      isCollapsible = hasTitle ? true : (note.text.length > 100 || note.text.includes("\n"));
    } else {
      isCollapsible = note.text.length > 260 || note.text.split("\n").length > 5;
    }

    const showBody = currentDisplayMode !== "compact" || !hasTitle || isExpanded;

    if (showBody) {
      const content = document.createElement("div");
      if (isCollapsible && !isExpanded) {
        content.className = currentDisplayMode === "compact"
          ? "note-content note-content--compact"
          : "note-content note-content--collapsed";
      } else {
        content.className = "note-content";
      }
      renderNoteContent(content, note.text);
      article.appendChild(content);
    }

    if (isCollapsible) {
      const moreBtn = document.createElement("button");
      moreBtn.type = "button";
      moreBtn.className = "mini-btn view-more-btn";
      moreBtn.textContent = isExpanded ? "Show less" : "View more";
      moreBtn.addEventListener("click", () => {
        if (expandedNoteIds.has(note.id)) {
          expandedNoteIds.delete(note.id);
        } else {
          expandedNoteIds.add(note.id);
        }
        renderNotes();
      });
      article.appendChild(moreBtn);
    }
  }

  return article;
}

function renderNotes() {
  const filter = searchInput.value.trim().toLowerCase();
  const visible = filter
    ? allNotes.filter(
        (n) =>
          n.title.toLowerCase().includes(filter) ||
          n.text.toLowerCase().includes(filter)
      )
    : allNotes;

  notesCount.textContent =
    visible.length === 1 ? "1 note" : `${visible.length} notes`;
  notesList.replaceChildren();

  if (visible.length === 0) {
    emptyState.classList.remove("hidden");
    return;
  }

  emptyState.classList.add("hidden");
  const fragment = document.createDocumentFragment();
  visible.forEach((note, index) => {
    fragment.appendChild(createNoteElement(note, index, visible));
  });
  notesList.appendChild(fragment);
}

function connectWorkspace(workspaceId) {
  if (unsubscribe) {
    unsubscribe();
    unsubscribe = null;
  }

  currentWorkspaceId = workspaceId;
  editingNoteId = null;
  isReordering = false;
  isSettingsOpen = false;
  reorderBtn.classList.remove("mini-btn--primary");
  reorderBtn.textContent = "Reorder";
  hasSnapshotError = false;
  keyInput.value = "";
  keyPanel.classList.add("hidden");
  settingsPanel.classList.add("hidden");
  appMain.classList.remove("hidden");
  settingsBtn.classList.remove("hidden");
  lockBtn.classList.remove("hidden");
  showError("");
  setSyncStatus(navigator.onLine ? "Syncing..." : "Offline · Not synced", "pending");

  const notesQuery = query(
    collection(db, "workspaces", workspaceId, "notes"),
    orderBy("createdAt", "desc"),
    limit(200)
  );

  unsubscribe = onSnapshot(
    notesQuery,
    { includeMetadataChanges: true },
    (snapshot) => {
      hasSnapshotError = false;
      showError("");
      allNotes = snapshot.docs
        .map((docSnap) => {
          const d = docSnap.data();
          return {
            id: docSnap.id,
            title: d.title || "",
            text: d.text || "",
            createdAt: d.createdAt || null,
            updatedAt: d.updatedAt || null,
            order: typeof d.order === "number" ? d.order : null,
            pending: docSnap.metadata.hasPendingWrites,
          };
        })
        .sort((a, b) => noteSortKey(b) - noteSortKey(a));
      updateSyncBanner();
      renderNotes();
      if (isSettingsOpen) updateSettingsView();
    },
    (err) => {
      hasSnapshotError = true;
      updateSyncBanner();
      showError(`Firestore error: ${err.message}`);
    }
  );
}

function saveManualNote() {
  const title = titleInput.value.trim();
  const text = noteInput.value.trim();
  if ((!text && !title) || !currentWorkspaceId) return;

  titleInput.value = "";
  noteInput.value = "";
  showError("");

  if (!navigator.onLine) {
    showToast("Saved offline · Will sync once online");
  }

  const maxOrder = allNotes.reduce((max, n) => Math.max(max, noteSortKey(n)), 0);
  const nextOrder = Math.max(Date.now(), maxOrder + 1);

  addDoc(collection(db, "workspaces", currentWorkspaceId, "notes"), {
    title,
    text,
    order: nextOrder,
    createdAt: serverTimestamp(),
  })
    .then(() => {
      if (navigator.onLine) showToast("Synced");
    })
    .catch((err) => {
      showError(`Save failed: ${err.message}`);
    });

  noteInput.focus();
}

themeBtn.addEventListener("click", () => {
  const idx = THEMES.indexOf(currentThemePref);
  const next = THEMES[(idx + 1) % THEMES.length];
  applyTheme(next);
});

darkMediaQuery.addEventListener("change", () => {
  if (currentThemePref === "system") {
    applyTheme("system");
  }
});

settingsBtn.addEventListener("click", () => {
  if (isSettingsOpen) {
    closeSettings();
  } else {
    openSettings();
  }
});

settingsBackBtn.addEventListener("click", closeSettings);
themeSelect.addEventListener("change", () => applyTheme(themeSelect.value));
displayModeSelect.addEventListener("change", () => applyDisplayMode(displayModeSelect.value));

settingsReorderBtn.addEventListener("click", () => {
  isReordering = true;
  editingNoteId = null;
  reorderBtn.classList.add("mini-btn--primary");
  reorderBtn.textContent = "Done";
  closeSettings();
  showToast("Reorder your notes, then tap Done to save");
});

settingsLogoutBtn.addEventListener("click", lockWorkspace);

lockBtn.addEventListener("click", lockWorkspace);

reorderBtn.addEventListener("click", () => {
  isReordering = !isReordering;
  editingNoteId = null;
  reorderBtn.classList.toggle("mini-btn--primary", isReordering);
  reorderBtn.textContent = isReordering ? "Done" : "Reorder";
  renderNotes();
  showToast(
    isReordering
      ? "Reorder your notes, then tap Done to save"
      : "Order saved"
  );
});

toggleKeyBtn.addEventListener("click", () => {
  const hidden = keyInput.type === "password";
  keyInput.type = hidden ? "text" : "password";
  toggleKeyBtn.textContent = hidden ? "Hide" : "Show";
  keyInput.focus();
});

keyForm.addEventListener("submit", (e) => {
  e.preventDefault();
  const key = keyInput.value.trim();
  if (key) {
    connectWorkspace(key);
  }
});

noteForm.addEventListener("submit", (e) => {
  e.preventDefault();
  saveManualNote();
});

noteInput.addEventListener("keydown", (e) => {
  if ((e.ctrlKey || e.metaKey) && e.key === "Enter") {
    e.preventDefault();
    saveManualNote();
    return;
  }
  handleNumberedEnter(noteInput, e);
});

listBtn.addEventListener("click", () => insertNumberedStart(noteInput));
searchInput.addEventListener("input", renderNotes);
goTopBtn.addEventListener("click", () => {
  window.scrollTo({ top: 0, behavior: "smooth" });
  setTimeout(() => noteInput.focus(), 250);
});
window.addEventListener("scroll", () => {
  if (!currentWorkspaceId || isSettingsOpen) {
    goTopBtn.classList.add("hidden");
    return;
  }
  goTopBtn.classList.toggle("hidden", window.scrollY < 180);
});
window.addEventListener("online", updateSyncBanner);
window.addEventListener("offline", updateSyncBanner);

initPreferences();
keyInput.focus();
