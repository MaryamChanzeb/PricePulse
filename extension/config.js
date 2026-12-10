// Where the Price Pulse server runs - the only place the extension keeps this address.
// For an online server, change it (for example 'https://price-pulse.onrender.com', no "/" at the end)
// AND put the same address followed by /* in "host_permissions" in manifest.json, then reload the extension.
const API_ORIGIN = 'http://localhost:8080';

// Changes with every version of the extension's files. Chrome reads the popup's files from disk each time it opens,
// but keeps an older background worker running until the extension is reloaded; the popup compares this value with
// the worker's and reloads the extension when they differ, so the two always match.
const PP_BUILD = '2026-12-10.5';
