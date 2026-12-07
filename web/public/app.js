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
} from "https://www.gstatic.com/firebasejs/11.1.0/firebase-firestore.js";
import { firebaseConfig } from "./firebase-config.js";

const THEME_STORAGE_KEY = "sharenote_theme";
const URL_REGEX = /(https?:\/\/[^\s<>"']+)/gi;

const app = initializeApp(firebaseConfig);
const db = getFirestore(app);

const statusBadge = document.getElementById("status-badge");
const statusLabel = statusBadge.querySelector(".status-label");
const lockBtn = document.getElementById("lock-btn");
const themeBtn = document.getElementById("theme-btn");
const keyPanel = document.getElementById("key-panel");
const keyForm = document.getElementById("key-form");
const keyInput = document.getElementById("key-input");
const toggleKeyBtn = document.getElementById("toggle-key-btn");
const appMain = document.getElementById("app-main");
const noteForm = document.getElementById("note-form");
const noteInput = document.getElementById("note-input");
const saveBtn = document.getElementById("save-btn");
const errorBanner = document.getElementById("error-banner");
const notesCount = document.getElementById("notes-count");
const notesList = document.getElementById("notes-list");
const emptyState = document.getElementById("empty-state");

let unsubscribe = null;
let currentWorkspaceId = "";

function initTheme() {
  const saved = localStorage.getItem(THEME_STORAGE_KEY);
  const prefersDark = window.matchMedia("(prefers-color-scheme: dark)").matches;
  applyTheme(saved || (prefersDark ? "dark" : "light"));
}

function applyTheme(theme) {
  document.documentElement.setAttribute("data-theme", theme);
  localStorage.setItem(THEME_STORAGE_KEY, theme);
  themeBtn.textContent = theme === "dark" ? "Light" : "Dark";
}

function setStatus(text, variant = "idle") {
  statusLabel.textContent = text;
  statusBadge.className = `status status--${variant}`;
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
  keyInput.value = "";
  keyInput.type = "password";
  toggleKeyBtn.textContent = "Show";
  noteInput.value = "";
  notesCount.textContent = "0 notes";
  notesList.replaceChildren();
  emptyState.classList.add("hidden");
  showError("");
  appMain.classList.add("hidden");
  lockBtn.classList.add("hidden");
  keyPanel.classList.remove("hidden");
  setStatus("Locked", "idle");
  keyInput.focus();
}

function formatTimestamp(ts) {
  if (!ts || typeof ts.toDate !== "function") {
    return "Just now...";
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

function createNoteElement(noteId, data) {
  const article = document.createElement("article");
  article.className = "note-item";

  const meta = document.createElement("div");
  meta.className = "note-meta";

  const time = document.createElement("span");
  time.className = "note-time";
  time.textContent = formatTimestamp(data.createdAt);

  const actions = document.createElement("div");
  actions.className = "note-actions";

  const copyBtn = document.createElement("button");
  copyBtn.type = "button";
  copyBtn.className = "btn btn--small";
  copyBtn.textContent = "Copy";
  copyBtn.addEventListener("click", async () => {
    try {
      await navigator.clipboard.writeText(data.text || "");
      copyBtn.textContent = "Copied";
      copyBtn.classList.add("btn--copied");
      setTimeout(() => {
        copyBtn.textContent = "Copy";
        copyBtn.classList.remove("btn--copied");
      }, 1500);
    } catch {
      showError("Clipboard permission denied.");
    }
  });

  const deleteBtn = document.createElement("button");
  deleteBtn.type = "button";
  deleteBtn.className = "btn btn--small";
  deleteBtn.textContent = "Delete";
  let confirmTimer = null;
  let armed = false;

  deleteBtn.addEventListener("click", async () => {
    if (!armed) {
      armed = true;
      deleteBtn.textContent = "Confirm?";
      deleteBtn.classList.add("btn--danger");
      confirmTimer = setTimeout(() => {
        armed = false;
        deleteBtn.textContent = "Delete";
        deleteBtn.classList.remove("btn--danger");
      }, 3000);
      return;
    }

    clearTimeout(confirmTimer);
    deleteBtn.disabled = true;
    try {
      await deleteDoc(
        doc(db, "workspaces", currentWorkspaceId, "notes", noteId)
      );
    } catch (err) {
      showError(`Delete failed: ${err.message}`);
      deleteBtn.disabled = false;
    }
  });

  actions.appendChild(copyBtn);
  actions.appendChild(deleteBtn);
  meta.appendChild(time);
  meta.appendChild(actions);

  const body = document.createElement("p");
  body.className = "note-body";
  renderLinkifiedText(body, data.text || "");

  article.appendChild(meta);
  article.appendChild(body);
  return article;
}

function connectWorkspace(workspaceId) {
  if (unsubscribe) {
    unsubscribe();
    unsubscribe = null;
  }

  currentWorkspaceId = workspaceId;
  keyInput.value = "";
  keyPanel.classList.add("hidden");
  appMain.classList.remove("hidden");
  lockBtn.classList.remove("hidden");
  showError("");
  setStatus("Syncing...", "idle");

  const notesQuery = query(
    collection(db, "workspaces", workspaceId, "notes"),
    orderBy("createdAt", "desc"),
    limit(200)
  );

  unsubscribe = onSnapshot(
    notesQuery,
    (snapshot) => {
      setStatus("Live", "live");
      showError("");
      notesList.replaceChildren();

      const count = snapshot.size;
      notesCount.textContent = count === 1 ? "1 note" : `${count} notes`;

      if (snapshot.empty) {
        emptyState.classList.remove("hidden");
        return;
      }

      emptyState.classList.add("hidden");
      const fragment = document.createDocumentFragment();
      snapshot.forEach((docSnap) => {
        fragment.appendChild(createNoteElement(docSnap.id, docSnap.data()));
      });
      notesList.appendChild(fragment);
    },
    (err) => {
      setStatus("Error", "error");
      showError(`Firestore error: ${err.message}`);
    }
  );
}

async function saveManualNote() {
  const text = noteInput.value.trim();
  if (!text || !currentWorkspaceId) return;

  saveBtn.disabled = true;
  showError("");
  try {
    await addDoc(collection(db, "workspaces", currentWorkspaceId, "notes"), {
      text,
      createdAt: serverTimestamp(),
    });
    noteInput.value = "";
  } catch (err) {
    showError(`Save failed: ${err.message}`);
  } finally {
    saveBtn.disabled = false;
    noteInput.focus();
  }
}

themeBtn.addEventListener("click", () => {
  const current = document.documentElement.getAttribute("data-theme");
  applyTheme(current === "dark" ? "light" : "dark");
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
  }
});

initTheme();
keyInput.focus();
