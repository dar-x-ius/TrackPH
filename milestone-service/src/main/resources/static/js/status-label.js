// The asterisk leads on purpose: when a narrow column cuts a label short, the end goes first, so the front survives.
function statusLabel(status, needsReview) {
    return (needsReview ? '*' : '') + status;
}

// For text other people typed (vote reasons, usernames, file names) before it goes into innerHTML.
function esc(value) {
    return String(value ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
}
