// CodeMirror documents are immutable. Track their identity even when the UI
// throttles change events or an IME is composing text.
window.wuminDocument = (() => {
  let saved = null;
  let writing = null;
  let parts = [];
  let activeId = 0;
  const current = () => window.editor && window.editor.state.doc;

  return {
    dirty() {
      const doc = current();
      return doc ? doc !== saved : null;
    },
    stats() {
      const doc = current();
      if (!doc) return null;
      let words = 0;
      // CodeMirror exposes the lengths and lines without flattening the text.
      const word = /\S+/g;
      for (const line of doc.iterLines()) {
        while (word.test(line)) words++;
      }
      return [doc.length, doc.lines, words];
    },
    isCurrent(id) {
      return activeId !== 0 && id === activeId;
    },
    draft(id) {
      return this.isCurrent(id) && this.dirty() ? current().toString() : null;
    },
    capture(id) {
      if (!this.isCurrent(id)) return null;
      writing = current();
      return writing ? writing.toString() : null;
    },
    finishSave(success) {
      if (!writing) return false;
      if (success) saved = writing;
      writing = null;
      return !!success && current() === saved;
    },
    append(text, first) {
      if (first) parts = [];
      parts.push(text);
      return true;
    },
    replace(text, force, draft, id) {
      if (!Number.isSafeInteger(id) || id <= activeId) return false;
      if (text === null) text = parts.join("");
      parts = [];
      const doc = current();
      // An edit may have arrived while Android was reading the next file.
      if (!doc || (!force && doc !== saved)) return false;
      const normalized = text.replace(/\r\n?/g, "\n");
      const previous = window.editor.state;
      let loaded;
      try {
        window.setContent(normalized);
        loaded = current();
        if (!loaded || loaded.toString() !== normalized) throw Error("Incomplete load");
      } catch (error) {
        // The bundled fallback can clear the old text before a failed insert.
        if (current() !== doc) window.editor.setState(previous);
        return false;
      }
      activeId = id;
      writing = null;
      if (!draft) saved = loaded;
      return true;
    }
  };
})();
