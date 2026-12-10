/**
 * Shared helper for loading Leaflet + OpenStreetMap on demand. No API key, no billing account —
 * tiles come from the free OSM tile server, so pages just call TrackPHMaps.load() and get the
 * Leaflet `L` global back once it (and the heat-map plugin) are on the page.
 */
const TrackPHMaps = (function () {
    const LEAFLET_VERSION = '1.9.4';
    const HEAT_VERSION = '0.2.0';
    let loadPromise = null;

    function loadScript(src) {
        return new Promise((resolve, reject) => {
            const script = document.createElement('script');
            script.src = src;
            script.onload = resolve;
            script.onerror = () => reject(new Error('Failed to load ' + src));
            document.head.appendChild(script);
        });
    }

    function loadStylesheet(href) {
        const link = document.createElement('link');
        link.rel = 'stylesheet';
        link.href = href;
        document.head.appendChild(link);
    }

    function load() {
        if (loadPromise) return loadPromise;
        loadStylesheet('https://unpkg.com/leaflet@' + LEAFLET_VERSION + '/dist/leaflet.css');
        loadPromise = loadScript('https://unpkg.com/leaflet@' + LEAFLET_VERSION + '/dist/leaflet.js')
            .then(() => loadScript('https://unpkg.com/leaflet.heat@' + HEAT_VERSION + '/dist/leaflet-heat.js'))
            .then(() => window.L);
        return loadPromise;
    }

    function baseLayer() {
        return L.tileLayer('https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png', {
            maxZoom: 18,
            attribution: '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors'
        });
    }

    /** Renders a "map unavailable" placeholder into the given element (e.g. the CDN couldn't be reached). */
    function unavailable(el) {
        el.innerHTML = '<div class="empty-state"><p>Map unavailable right now &mdash; couldn\'t load the map library.</p></div>';
    }

    /**
     * Small click-to-place map for picking a project's exact coordinates. Starts centered on the
     * Philippines; clicking anywhere drops (or moves) a single marker and reports its new position.
     * Resolves to { setPin(lat, lng, keep) } so the address search can move the pin too (null if the map didn't load).
     * keep=false only previews: the marker moves but onChange isn't called, so nothing gets saved from a guess.
     */
    function initPinPicker(elId, initial, onChange, near) {
        const el = document.getElementById(elId);
        return load().then(L => {
            // `near` only centres the view (a milestone picker starts at its project); `initial` also drops the pin.
            const start = initial && initial.lat != null ? initial : near && near.lat != null ? near : null;
            const center = start ? [start.lat, start.lng] : [12.8797, 121.7740];
            const map = L.map(el).setView(center, start ? 13 : 6);
            baseLayer().addTo(map);

            let marker = null;
            function place(latlng) {
                if (marker) { marker.setLatLng(latlng); return; }
                marker = L.marker(latlng, { draggable: true }).addTo(map);
                marker.on('dragend', () => { const p = marker.getLatLng(); onChange(p.lat, p.lng); });
            }
            if (initial && initial.lat != null) place(center);

            map.on('click', e => { place(e.latlng); onChange(e.latlng.lat, e.latlng.lng); });
            return {
                clear() { if (marker) { marker.remove(); marker = null; } },
                setPin(lat, lng, keep) { place([lat, lng]); map.setView([lat, lng], 16); if (keep) onChange(lat, lng); }
            };
        }).catch(() => { unavailable(el); return null; });
    }

    // Philippines, as minLon,minLat,maxLon,maxLat, so "Quezon" doesn't suggest Quebec.
    const PH_BBOX = '116.9,4.5,126.7,21.2';

    function placeLabel(p) {
        const parts = [p.name, [p.housenumber, p.street].filter(Boolean).join(' '), p.district, p.city, p.county, p.state];
        return [...new Set(parts.filter(Boolean))].join(', ');
    }

    /**
     * Search-as-you-type for an address field. Each pause in typing asks Photon (an OpenStreetMap geocoder
     * built for autocomplete; Nominatim's policy forbids autocomplete use) for the closest places, lists them
     * under the field, and previews the best match on the pin picker so a bad address is obvious straight away.
     * Only picking a suggestion (which also replaces the typed text with the corrected address) keeps the pin:
     * the top match for a misspelled street can be somewhere else entirely.
     */
    function attachAddressSearch(input, pickerPromise) {
        const list = document.createElement('ul');
        list.id = input.id + '-suggestions';
        list.className = 'address-suggestions';
        list.setAttribute('role', 'listbox');
        list.hidden = true;
        const status = document.createElement('p');
        status.className = 'address-status';
        status.setAttribute('aria-live', 'polite');
        input.parentElement.style.position = 'relative';
        input.after(list, status);
        input.setAttribute('role', 'combobox');
        input.setAttribute('aria-autocomplete', 'list');
        input.setAttribute('aria-controls', list.id);
        input.setAttribute('aria-expanded', 'false');
        input.autocomplete = 'off';

        let timer = null, seq = 0, results = [], active = -1;

        function close() {
            list.hidden = true;
            input.setAttribute('aria-expanded', 'false');
            input.removeAttribute('aria-activedescendant');
            active = -1;
        }

        function highlight(i) {
            active = i;
            [...list.children].forEach((li, j) => li.setAttribute('aria-selected', String(j === i)));
            if (i >= 0) input.setAttribute('aria-activedescendant', `${list.id}-${i}`);
        }

        function pin(r, keep) {
            pickerPromise.then(picker => picker && picker.setPin(r.lat, r.lng, keep));
        }

        function choose(i) {
            const r = results[i];
            input.value = r.label;
            pin(r, true);
            status.textContent = 'Using this address and pin. You can still drag the pin to the exact spot.';
            close();
        }

        async function search(q) {
            const mine = ++seq;
            status.textContent = 'Looking up this address...';
            try {
                const res = await fetch(`https://photon.komoot.io/api/?q=${encodeURIComponent(q)}&limit=5&bbox=${PH_BBOX}`);
                const data = await res.json();
                if (mine !== seq) return; // a newer keystroke already started its own search
                results = data.features.map(f => ({ label: placeLabel(f.properties), lat: f.geometry.coordinates[1], lng: f.geometry.coordinates[0] }));
            } catch (e) {
                if (mine === seq) status.textContent = 'Address lookup is unavailable right now. You can still click the map to drop a pin.';
                return;
            }
            if (!results.length) {
                close();
                status.textContent = 'No place matches this address. Check the spelling, or click the map to drop a pin.';
                return;
            }
            list.innerHTML = '';
            results.forEach((r, i) => {
                const li = document.createElement('li');
                li.id = `${list.id}-${i}`;
                li.setAttribute('role', 'option');
                li.textContent = r.label;
                // mousedown, not click: click fires after the input's blur has already closed the list.
                li.addEventListener('mousedown', e => { e.preventDefault(); choose(i); });
                list.appendChild(li);
            });
            list.hidden = false;
            input.setAttribute('aria-expanded', 'true');
            highlight(-1);
            pin(results[0], false);
            status.textContent = `Map shows the closest match: ${results[0].label}. Pick the right suggestion to use it.`;
        }

        input.addEventListener('input', () => {
            clearTimeout(timer);
            const q = input.value.trim();
            if (q.length < 3) { close(); status.textContent = ''; return; }
            timer = setTimeout(() => search(q), 350);
        });
        input.addEventListener('keydown', e => {
            if (list.hidden) return;
            if (e.key === 'ArrowDown') { e.preventDefault(); highlight((active + 1) % results.length); }
            else if (e.key === 'ArrowUp') { e.preventDefault(); highlight((active - 1 + results.length) % results.length); }
            else if (e.key === 'Enter' && active >= 0) { e.preventDefault(); choose(active); }
            else if (e.key === 'Escape') close();
        });
        input.addEventListener('blur', close);
    }

    return { load, unavailable, initPinPicker, attachAddressSearch, baseLayer };
})();
