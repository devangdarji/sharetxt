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
} from "https://www.gstatic.com/firebasejs/11.1.0/firebase-firestore.js";
import { firebaseConfig } from "./firebase-config.js";

const THEME_STORAGE_KEY = "sharenote_theme";
const THEMES = ["light", "dark", "amoled"];
const THEME_LABELS = { light: "Light", dark: "Dark", amoled: "AMOLED" };
const URL_REGEX = /(https?:\/\/[^\s<>"']+)/gi;
const NUMBERED_LINE_REGEX = /^(\s*)(\d{1,3})\.\s+(.*)$/;
const EMPTY_NUMBERED_LINE_REGEX = /^(\s*)(\d{1,3})\.\s*$/;

const app = initializeApp(firebaseConfig);
const db = getFirestore(app);

const syncStatusEl = document.getElementById("sync-status");
const lockBtn = document.getElementById("lock-btn");
const themeBtn = document.getElementById("theme-btn");
const themeLabel = document.getElementById("theme-label");
const keyPanel = document.getElementById("key-panel");
const keyForm = document.getElementById("key-form");
const keyInput = document.getElementById("key-input");
const toggleKeyBtn = document.getElementById("toggle-key-btn");
const appMain = document.getElementById("app-main");
const noteForm = document.getElementById("note-form");
const titleInput = document.getElementById("title-input");
const noteInput = document.getElementById("note-input");
const listBtn = document.getElementById("list-btn");
const saveBtn = document.getElementById("save-btn");
const searchInput = document.getElementById("search-input");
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
let hasSnapshotError = false;
let toastTimer = null;

function initTheme() {
  const saved = localStorage.getItem(THEME_STORAGE_KEY);
  const prefersDark = window.matchMedia("(prefers-color-scheme: dark)").matches;
  const initial = THEMES.includes(saved) ? saved : (prefersDark ? "dark" : "light");
  applyTheme(initial);
}

function applyTheme(theme) {
  document.documentElement.setAttribute("data-theme", theme);
  localStorage.setItem(THEME_STORAGE_KEY, theme);
  const next = THEMES[(THEMES.indexOf(theme) + 1) % THEMES.length];
  themeLabel.textContent = `Theme: ${THEME_LABELS[theme]}`;
  themeBtn.title = `Switch to ${THEME_LABELS[next]} theme`;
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
    return;
  }
  setSyncStatus("Synced", "synced");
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

function renderLinkifiedText(container, text) {
  let lastIndex = 0;
  URL_REGEX.lastIndex = 0;
  let match;

  while ((match = URL_REGEX.exec(text)) !== null) {
    if (match.index > lastIndex) {
      container.appendChild(
        document.createTextNode(text.slice(lastIndex, match.index))
      );
    }

    let url = match[0];
    let trailing = "";
    while (/[),.!?;:]$/.test(url)) {
      trailing = url.slice(-1) + trailing;
      url = url.slice(0, -1);
    }

    const link = document.createElement("a");
    link.href = url;
    link.target = "_blank";
    link.rel = "noopener noreferrer";
    link.textContent = url;
    container.appendChild(link);

    if (trailing) {
      container.appendChild(document.createTextNode(trailing));
    }
    lastIndex = match.index + match[0].length;
  }

  if (lastIndex < text.length) {
    container.appendChild(document.createTextNode(text.slice(lastIndex)));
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

function createNoteElement(note) {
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

  if (!isEditing) {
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
    editArea.addEventListener("keydown", (e) => handleNumberedEnter(editArea, e));

    const editActions = document.createElement("div");
    editActions.className = "edit-actions";

    const cancelBtn = document.createElement("button");
    cancelBtn.type = "button";
    cancelBtn.className = "mini-btn";
    cancelBtn.textContent = "Cancel";
    cancelBtn.addEventListener("click", () => {
      editingNoteId = null;
      renderNotes();
    });

    const updateBtn = document.createElement("button");
    updateBtn.type = "button";
    updateBtn.className = "mini-btn mini-btn--primary";
    updateBtn.textContent = "Save";
    updateBtn.addEventListener("click", () => {
      const nextTitle = editTitle.value.trim();
      const nextText = editArea.value.trim();
      if (!nextText && !nextTitle) return;

      editingNoteId = null;
      updateDoc(doc(db, "workspaces", currentWorkspaceId, "notes", note.id), {
        title: nextTitle,
        text: nextText,
        updatedAt: serverTimestamp(),
      })
        .then(() => showToast(navigator.onLine ? "Updated" : "Updated offline · Will sync"))
        .catch((err) => showError(`Update failed: ${err.message}`));
    });

    editActions.appendChild(cancelBtn);
    editActions.appendChild(updateBtn);
    editBox.appendChild(editTitle);
    editBox.appendChild(editArea);
    editBox.appendChild(editActions);
    article.appendChild(editBox);
    return article;
  }

  if (note.title) {
    const titleEl = document.createElement("h3");
    titleEl.className = "note-title";
    titleEl.textContent = note.title;
    article.appendChild(titleEl);
  }

  if (note.text) {
    const isLong = note.text.length > 260 || note.text.split("\n").length > 5;
    const isExpanded = expandedNoteIds.has(note.id);

    const content = document.createElement("div");
    content.className =
      isLong && !isExpanded
        ? "note-content note-content--collapsed"
        : "note-content";
    renderNoteContent(content, note.text);
    article.appendChild(content);

    if (isLong) {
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
  visible.forEach((note) => {
    fragment.appendChild(createNoteElement(note));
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
  hasSnapshotError = false;
  keyInput.value = "";
  keyPanel.classList.add("hidden");
  appMain.classList.remove("hidden");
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
      allNotes = snapshot.docs.map((docSnap) => {
        const d = docSnap.data();
        return {
          id: docSnap.id,
          title: d.title || "",
          text: d.text || "",
          createdAt: d.createdAt || null,
          updatedAt: d.updatedAt || null,
          pending: docSnap.metadata.hasPendingWrites,
        };
      });
      updateSyncBanner();
      renderNotes();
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

  addDoc(collection(db, "workspaces", currentWorkspaceId, "notes"), {
    title,
    text,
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
  const current = document.documentElement.getAttribute("data-theme");
  const idx = THEMES.indexOf(current);
  const next = THEMES[(idx + 1) % THEMES.length];
  applyTheme(next);
});

lockBtn.addEventListener("click", lockWorkspace);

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
  if (!currentWorkspaceId) {
    goTopBtn.classList.add("hidden");
    return;
  }
  goTopBtn.classList.toggle("hidden", window.scrollY < 180);
});
window.addEventListener("online", updateSyncBanner);
window.addEventListener("offline", updateSyncBanner);

initTheme();
keyInput.focus();
