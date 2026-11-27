// ===================== Buscador de vehículos =====================

var FACET_LABELS = {
    market: 'Mercado',
    make: 'Marca',
    fuel: 'Combustible',
    tech: 'Tecnología',
    body: 'Carrocería',
    drive: 'Tracción',
    trans: 'Transmisión'
};
var FACET_VISIBLE = 6;      // valores visibles antes de "Ver todos"
var FACET_VISIBLE_MAKE = 10;
var PAGE_SIZE = 20;
var DEBOUNCE_MS = 300;
var RETRY_MS = 2000;

var searchState = {
    q: '',
    yearFrom: '',
    yearTo: '',
    maxConsumption: '',
    sort: 'relevance',
    page: 0,
    selected: {}            // { make: ['Toyota', 'Honda'], fuel: [...] }
};
var facetUi = {};           // { make: { expanded: false, filter: '' } }
var lastResults = [];
var requestSeq = 0;
var debounceTimer = null;
var yearsInitialized = false;
var lastMakes = [];
var addVehicleEnabled = false;

document.addEventListener('DOMContentLoaded', function() {
    readStateFromUrl();
    syncControlsFromState();

    document.getElementById('searchForm').addEventListener('submit', function(e) {
        e.preventDefault();
        clearTimeout(debounceTimer);
        searchState.q = document.getElementById('searchQuery').value.trim();
        newSearch();
    });
    document.getElementById('searchQuery').addEventListener('input', function(e) {
        clearTimeout(debounceTimer);
        debounceTimer = setTimeout(function() {
            searchState.q = e.target.value.trim();
            newSearch();
        }, DEBOUNCE_MS);
    });

    ['yearFrom', 'yearTo', 'maxConsumption', 'sort'].forEach(function(id) {
        document.getElementById(id).addEventListener('change', function(e) {
            searchState[id] = e.target.value;
            newSearch();
        });
    });

    document.getElementById('btnClearFilters').addEventListener('click', clearAllFilters);

    initAddVehicleForm();
    runSearch();
});

function newSearch() {
    searchState.page = 0;
    runSearch();
}

function clearAllFilters() {
    searchState.yearFrom = '';
    searchState.yearTo = '';
    searchState.maxConsumption = '';
    searchState.selected = {};
    Object.keys(facetUi).forEach(function(k) { facetUi[k].filter = ''; });
    syncControlsFromState();
    newSearch();
}

// ---------- Estado <-> URL (para poder compartir / recargar la búsqueda)

function buildParams(includePaging) {
    var p = new URLSearchParams();
    if (searchState.q) p.set('q', searchState.q);
    if (searchState.yearFrom) p.set('yearFrom', searchState.yearFrom);
    if (searchState.yearTo) p.set('yearTo', searchState.yearTo);
    if (searchState.maxConsumption) p.set('maxConsumption', searchState.maxConsumption);
    if (searchState.sort && searchState.sort !== 'relevance') p.set('sort', searchState.sort);
    Object.keys(searchState.selected).forEach(function(key) {
        searchState.selected[key].forEach(function(v) { p.append(key, v); });
    });
    if (searchState.page > 0) p.set('page', searchState.page);
    if (includePaging) p.set('size', PAGE_SIZE);
    return p;
}

function readStateFromUrl() {
    var p = new URLSearchParams(window.location.search);
    searchState.q = p.get('q') || '';
    searchState.yearFrom = p.get('yearFrom') || '';
    searchState.yearTo = p.get('yearTo') || '';
    searchState.maxConsumption = p.get('maxConsumption') || '';
    searchState.sort = p.get('sort') || 'relevance';
    searchState.page = parseInt(p.get('page'), 10) || 0;
    Object.keys(FACET_LABELS).forEach(function(key) {
        var values = p.getAll(key);
        if (values.length) searchState.selected[key] = values;
    });
}

function syncControlsFromState() {
    document.getElementById('searchQuery').value = searchState.q;
    ['yearFrom', 'yearTo', 'maxConsumption', 'sort'].forEach(function(id) {
        document.getElementById(id).value = searchState[id];
    });
}

// ---------- Petición

function runSearch() {
    var seq = ++requestSeq;
    var query = buildParams(false).toString();
    history.replaceState(null, '', query ? '?' + query : window.location.pathname);

    showLoading('Buscando...');
    fetch('/api/vehicles/search?' + buildParams(true).toString())
        .then(function(r) {
            return r.json().then(function(body) { return { status: r.status, body: body }; });
        })
        .then(function(res) {
            if (seq !== requestSeq) return;     // llegó una respuesta más reciente
            if (res.status === 503) {
                if (res.body.status === 'loading') {
                    showLoading('Cargando el catálogo de vehículos (la primera vez puede tardar unos segundos)...');
                    setTimeout(function() { if (seq === requestSeq) runSearch(); }, RETRY_MS);
                } else {
                    hideLoading();
                    showMessage('No se pudo cargar el catálogo de vehículos: ' + res.body.message);
                }
                return;
            }
            hideLoading();
            renderSearch(res.body);
        })
        .catch(function() {
            if (seq !== requestSeq) return;
            hideLoading();
            showMessage('Error de conexión con el servidor. Inténtalo de nuevo.');
        });
}

function showLoading(text) {
    document.getElementById('loadingText').textContent = text;
    document.getElementById('loading').style.display = 'flex';
}

function hideLoading() {
    document.getElementById('loading').style.display = 'none';
}

function showMessage(text) {
    var el = document.getElementById('searchMessage');
    el.textContent = text;
    el.style.display = text ? 'block' : 'none';
}

// ---------- Render

function renderSearch(data) {
    lastMakes = (data.facets.make || []).map(function(f) { return f.value; });
    document.getElementById('addVehicleBox').classList.toggle('highlight', data.total === 0);
    document.getElementById('europeNotice').style.display = data.europeanDataAvailable ? 'none' : 'block';
    initYearSelects(data.yearMin, data.yearMax);
    renderFacets(data.facets);
    renderActiveFilters();
    renderResults(data);
    renderPagination(data);
}

function initYearSelects(min, max) {
    if (yearsInitialized || !min || !max) return;
    yearsInitialized = true;
    ['yearFrom', 'yearTo'].forEach(function(id) {
        var select = document.getElementById(id);
        for (var y = max; y >= min; y--) {
            var opt = document.createElement('option');
            opt.value = y;
            opt.textContent = y;
            select.appendChild(opt);
        }
        select.value = searchState[id];
    });
}

function renderFacets(facets) {
    Object.keys(FACET_LABELS).forEach(function(key) {
        // Mercado y marca van arriba del todo, antes del año
        var top = key === 'market' || key === 'make';
        var container = document.getElementById(top ? 'facetMake' : 'facetContainer');
        var group = ensureFacetGroup(container, key);
        renderFacetValues(group, key, facets[key] || []);
    });
}

function ensureFacetGroup(container, key) {
    var group = document.getElementById('facet-' + key);
    if (group) return group;

    facetUi[key] = facetUi[key] || { expanded: false, filter: '' };
    group = document.createElement('div');
    group.className = 'filter-group';
    group.id = 'facet-' + key;

    var title = document.createElement('h4');
    title.textContent = FACET_LABELS[key];
    group.appendChild(title);

    if (key === 'make') {
        var input = document.createElement('input');
        input.type = 'text';
        input.className = 'facet-filter';
        input.placeholder = 'Filtrar marcas...';
        input.addEventListener('input', function() {
            facetUi[key].filter = input.value;
            renderFacetValues(group, key, group._values || []);
        });
        group.appendChild(input);
    }

    var list = document.createElement('ul');
    list.className = 'facet-list';
    group.appendChild(list);

    var more = document.createElement('button');
    more.type = 'button';
    more.className = 'btn-link facet-more';
    more.addEventListener('click', function() {
        facetUi[key].expanded = !facetUi[key].expanded;
        renderFacetValues(group, key, group._values || []);
    });
    group.appendChild(more);

    container.appendChild(group);
    return group;
}

function renderFacetValues(group, key, values) {
    group._values = values;
    var selected = searchState.selected[key] || [];
    var ui = facetUi[key];
    var filter = normalizeText(ui.filter);

    // Los marcados siempre se muestran primero
    var ordered = values.filter(function(v) { return selected.indexOf(v.value) !== -1; })
        .concat(values.filter(function(v) { return selected.indexOf(v.value) === -1; }));
    if (filter) {
        ordered = ordered.filter(function(v) { return normalizeText(v.value).indexOf(filter) !== -1; });
    }
    var visibleCount = key === 'make' ? FACET_VISIBLE_MAKE : FACET_VISIBLE;
    var limit = ui.expanded || filter ? ordered.length : Math.max(visibleCount, selected.length);
    var visible = ordered.slice(0, limit);

    var list = group.querySelector('.facet-list');
    list.innerHTML = '';
    visible.forEach(function(item) {
        var li = document.createElement('li');
        var label = document.createElement('label');
        label.className = 'facet-option' + (item.count === 0 ? ' empty' : '');

        var checkbox = document.createElement('input');
        checkbox.type = 'checkbox';
        checkbox.checked = selected.indexOf(item.value) !== -1;
        checkbox.addEventListener('change', function() { toggleFacet(key, item.value, checkbox.checked); });

        var name = document.createElement('span');
        name.className = 'facet-name';
        name.textContent = item.value;

        var count = document.createElement('span');
        count.className = 'facet-count';
        count.textContent = item.count.toLocaleString('es-ES');

        label.appendChild(checkbox);
        label.appendChild(name);
        label.appendChild(count);
        li.appendChild(label);
        list.appendChild(li);
    });
    if (!visible.length) {
        var empty = document.createElement('li');
        empty.className = 'facet-empty';
        empty.textContent = 'Sin coincidencias';
        list.appendChild(empty);
    }

    var more = group.querySelector('.facet-more');
    var hidden = ordered.length - Math.max(visibleCount, selected.length);
    more.style.display = !filter && hidden > 0 ? 'inline-block' : 'none';
    more.textContent = ui.expanded ? 'Ver menos' : 'Ver todos (' + ordered.length + ')';
}

function toggleFacet(key, value, checked) {
    var list = (searchState.selected[key] || []).filter(function(v) { return v !== value; });
    if (checked) list.push(value);
    if (list.length) {
        searchState.selected[key] = list;
    } else {
        delete searchState.selected[key];
    }
    newSearch();
}

function renderActiveFilters() {
    var container = document.getElementById('activeFilters');
    container.innerHTML = '';

    function chip(text, onRemove) {
        var b = document.createElement('button');
        b.type = 'button';
        b.className = 'filter-chip';
        b.title = 'Quitar filtro';
        b.textContent = text + ' ✕';
        b.addEventListener('click', onRemove);
        container.appendChild(b);
    }

    if (searchState.yearFrom || searchState.yearTo) {
        var text = searchState.yearFrom && searchState.yearTo
            ? searchState.yearFrom + ' – ' + searchState.yearTo
            : (searchState.yearFrom ? 'Desde ' + searchState.yearFrom : 'Hasta ' + searchState.yearTo);
        chip('Año: ' + text, function() {
            searchState.yearFrom = '';
            searchState.yearTo = '';
            syncControlsFromState();
            newSearch();
        });
    }
    if (searchState.maxConsumption) {
        chip('≤ ' + searchState.maxConsumption + ' L/100km', function() {
            searchState.maxConsumption = '';
            syncControlsFromState();
            newSearch();
        });
    }
    Object.keys(searchState.selected).forEach(function(key) {
        searchState.selected[key].forEach(function(value) {
            chip(value, function() { toggleFacet(key, value, false); });
        });
    });
}

function renderResults(data) {
    var list = document.getElementById('searchResultsList');
    list.innerHTML = '';
    lastResults = data.results;

    document.getElementById('resultsCount').textContent =
        data.total.toLocaleString('es-ES') + (data.total === 1 ? ' vehículo' : ' vehículos');

    if (!data.total) {
        showMessage('No hay vehículos que coincidan. Prueba con otras palabras o quita algún filtro.');
        return;
    }
    showMessage('');

    var selectedId = window.selectedVehicle ? window.selectedVehicle.id : null;
    data.results.forEach(function(v) {
        list.appendChild(buildVehicleCard(v, v.id === selectedId));
    });
}

function buildVehicleCard(v, isSelected) {
    var card = document.createElement('button');
    card.type = 'button';
    card.className = 'vehicle-card' + (isSelected ? ' selected' : '');
    card.dataset.id = v.id;
    card.addEventListener('click', function() { selectVehicle(v); });

    var info = document.createElement('div');
    info.className = 'vc-info';

    var title = document.createElement('div');
    title.className = 'vc-title';
    title.textContent = v.make + ' ' + v.model + ' ';
    var year = document.createElement('span');
    year.className = 'vc-year';
    year.textContent = v.year;
    title.appendChild(year);
    info.appendChild(title);

    var sub = document.createElement('div');
    sub.className = 'vc-sub';
    sub.textContent = [v.version, v.version ? null : engineText(v), v.version ? null : powerText(v), v.transmission,
        v.driveLabel !== 'Desconocido' ? v.driveLabel : null].filter(Boolean).join(' · ');
    info.appendChild(sub);

    var tags = document.createElement('div');
    tags.className = 'vc-tags';
    [v.market, v.fuelLabel, v.technology !== 'Convencional' ? v.technology : null,
        v.bodyType !== 'Desconocido' ? v.bodyType : null]
        .filter(Boolean)
        .forEach(function(t) {
            var tag = document.createElement('span');
            tag.className = 'tag' + (t === v.market ? ' tag-market' : '');
            tag.textContent = t;
            tags.appendChild(tag);
        });
    info.appendChild(tags);

    var consumption = document.createElement('div');
    consumption.className = 'vc-consumption';
    var main = document.createElement('strong');
    var unit = document.createElement('span');
    var extra = document.createElement('small');
    if (isElectric(v)) {
        var kwh = kwhPer100km(v, v.combinedMpg);
        main.textContent = kwh > 0 ? kwh.toFixed(1) : '-';
        unit.textContent = ' kWh/100km';
        extra.textContent = v.evRangeMiles ? 'Autonomía ' + Math.round(v.evRangeMiles * 1.60934) + ' km' : '';
    } else {
        main.textContent = v.combinedMpg > 0 ? (235.215 / v.combinedMpg).toFixed(1) : '-';
        unit.textContent = ' L/100km';
        extra.textContent = v.registrationsSpain
            ? v.registrationsSpain.toLocaleString('es-ES') + ' matriculados en España'
            : (v.source === 'EPA' ? v.combinedMpg + ' MPG combinado' : 'WLTP combinado');
    }
    consumption.appendChild(main);
    consumption.appendChild(unit);
    consumption.appendChild(extra);

    card.appendChild(info);
    card.appendChild(consumption);
    return card;
}

function renderPagination(data) {
    var nav = document.getElementById('pagination');
    nav.innerHTML = '';
    if (data.totalPages <= 1) return;

    function pageButton(text, page, disabled) {
        var b = document.createElement('button');
        b.type = 'button';
        b.className = 'page-btn';
        b.textContent = text;
        b.disabled = disabled;
        b.addEventListener('click', function() {
            searchState.page = page;
            runSearch();
            document.querySelector('.search-main').scrollIntoView({ behavior: 'smooth', block: 'start' });
        });
        nav.appendChild(b);
    }

    pageButton('← Anterior', data.page - 1, data.page === 0);
    var info = document.createElement('span');
    info.className = 'page-info';
    info.textContent = 'Página ' + (data.page + 1) + ' de ' + data.totalPages.toLocaleString('es-ES');
    nav.appendChild(info);
    pageButton('Siguiente →', data.page + 1, data.page >= data.totalPages - 1);
}

// ---------- Detalle del vehículo seleccionado

function selectVehicle(v) {
    document.querySelectorAll('.vehicle-card').forEach(function(card) {
        card.classList.toggle('selected', String(v.id) === card.dataset.id);
    });
    displayVehicle(v);
    document.getElementById('results').scrollIntoView({ behavior: 'smooth', block: 'start' });
}

function displayVehicle(v) {
    var name = v.make + ' ' + v.model + ' (' + v.year + ')';
    var electric = isElectric(v);
    var european = v.source === 'EEA';
    document.getElementById('vehicleName').textContent =
        name + (v.version ? ' · ' + v.version : '') + (v.originalMake ? ' (en Reino Unido: ' + v.originalMake + ')' : '');
    document.getElementById('vehicleClass').textContent = v.vehicleClass || (v.bodyType !== 'Desconocido' && v.bodyType) || '-';
    document.getElementById('engine').textContent = engineText(v) || (electric ? 'Eléctrico' : '-');
    document.getElementById('power').textContent = powerText(v) || '-';
    document.getElementById('transmission').textContent = v.transmission || '-';
    document.getElementById('drive').textContent = v.drive || '-';
    document.getElementById('fuelType').textContent =
        [v.fuelLabel || v.fuelType1 || v.fuelType, v.technology !== 'Convencional' ? v.technology : null]
            .filter(Boolean).join(' · ') || '-';
    document.getElementById('market').textContent = v.market || '-';
    document.getElementById('registrationsRow').style.display = european ? '' : 'none';
    document.getElementById('registrations').textContent = european
        ? (v.registrationsSpain || 0).toLocaleString('es-ES') + ' en España · '
            + (v.registrationsEurope || 0).toLocaleString('es-ES') + ' en Europa'
        : '';

    var notes = {
        EEA: 'Dato oficial WLTP de la Agencia Europea de Medio Ambiente. Solo se publica el consumo combinado, '
            + 'por eso ciudad y carretera muestran el mismo valor.',
        VCA: 'Dato oficial WLTP de la guía de consumo del Reino Unido (VCA). Ciudad = fases baja y media; '
            + 'carretera = fases alta y extra alta.'
            + (v.technology === 'Híbrido enchufable' ? ' El combinado incluye la parte eléctrica; ciudad y carretera son con la batería agotada.' : ''),
        EPA: 'Dato oficial de la EPA (EE.UU.).',
        USER: 'Coche añadido por un usuario: el consumo no es un dato oficial.'
    };
    document.getElementById('consumptionNote').textContent = notes[v.source] || '';

    var metricUnit = electric ? ' kWh/100km' : ' L/100km';
    var metric = electric
        ? function(mpg) { var k = kwhPer100km(v, mpg); return k > 0 ? k.toFixed(1) : '-'; }
        : lPer100;
    var mpgUnit = electric ? ' MPGe' : ' MPG';
    document.getElementById('cityMpg').textContent = v.cityMpg + mpgUnit;
    document.getElementById('hwyMpg').textContent = v.highwayMpg + mpgUnit;
    document.getElementById('combMpg').textContent = v.combinedMpg + mpgUnit;

    document.getElementById('cityLkm').textContent = metric(v.cityMpg) + metricUnit;
    document.getElementById('hwyLkm').textContent = metric(v.highwayMpg) + metricUnit;
    document.getElementById('combLkm').textContent = metric(v.combinedMpg) + metricUnit;

    document.getElementById('co2').textContent = (v.co2GramsPerKm || 0).toFixed(0);

    document.getElementById('results').style.display = 'block';

    // Vehículo global para el cálculo de consumo en ruta (maps.js)
    window.selectedVehicle = {
        id: v.id,
        name: name,
        cityMpg: v.cityMpg,
        highwayMpg: v.highwayMpg,
        combinedMpg: v.combinedMpg,
        fuelType: v.fuelType1 || v.fuelType || '',
        // Para eléctricos, en kWh/100km (maps.js muestra la unidad según fuelType)
        cityLper100km: electric ? kwhPer100km(v, v.cityMpg) : (v.cityMpg > 0 ? 235.215 / v.cityMpg : 0),
        highwayLper100km: electric ? kwhPer100km(v, v.highwayMpg) : (v.highwayMpg > 0 ? 235.215 / v.highwayMpg : 0),
        combinedLper100km: electric ? kwhPer100km(v, v.combinedMpg) : (v.combinedMpg > 0 ? 235.215 / v.combinedMpg : 0)
    };

    var routeContent = document.getElementById('routeContent');
    var vehicleMsg = document.getElementById('vehicleRequiredMsg');
    if (routeContent) routeContent.style.display = 'block';
    if (vehicleMsg) vehicleMsg.style.display = 'none';
    var badge = document.getElementById('selectedVehicleBadge');
    if (badge) badge.textContent = name;
}

// ---------- Añadir un coche que no está en el catálogo

function initAddVehicleForm() {
    var form = document.getElementById('addVehicleForm');
    document.getElementById('avYear').max = new Date().getFullYear() + 1;

    document.getElementById('btnShowAddVehicle').addEventListener('click', function() {
        openAddVehicleForm();
    });
    document.getElementById('btnCancelAddVehicle').addEventListener('click', function() {
        form.style.display = 'none';
    });
    document.getElementById('avFuel').addEventListener('change', updateConsumptionUnits);
    form.addEventListener('submit', function(e) {
        e.preventDefault();
        submitAddVehicle();
    });

    fetch('/api/vehicles/custom/status')
        .then(function(r) { return r.json(); })
        .then(function(s) {
            addVehicleEnabled = !!s.enabled;
            document.getElementById('addVehicleDisabled').style.display = addVehicleEnabled ? 'none' : 'block';
            document.getElementById('btnSubmitAddVehicle').disabled = !addVehicleEnabled;
        })
        .catch(function() { /* se informará al guardar */ });
}

function openAddVehicleForm() {
    var form = document.getElementById('addVehicleForm');
    form.style.display = 'block';

    // Marcas conocidas como sugerencias
    var list = document.getElementById('avMakeList');
    list.innerHTML = '';
    lastMakes.slice().sort().forEach(function(m) {
        var o = document.createElement('option');
        o.value = m;
        list.appendChild(o);
    });

    // Rellena con lo que se buscó: "seat arona 2019" -> marca SEAT, modelo Arona, año 2019
    var make = document.getElementById('avMake');
    var model = document.getElementById('avModel');
    var year = document.getElementById('avYear');
    if (!make.value && !model.value && searchState.q) {
        var words = searchState.q.split(/\s+/);
        var yearWord = words.filter(function(w) { return /^(19|20)\d{2}$/.test(w); })[0];
        if (yearWord && !year.value) year.value = yearWord;
        words = words.filter(function(w) { return w !== yearWord; });
        var known = lastMakes.filter(function(m) { return normalizeText(m) === normalizeText(words[0] || ''); })[0];
        if (known) {
            make.value = known;
            model.value = words.slice(1).join(' ');
        } else {
            model.value = words.join(' ');
        }
    }
    clearFormErrors();
    showFormMessage('', '');
    updateConsumptionUnits();
    form.scrollIntoView({ behavior: 'smooth', block: 'center' });
    (make.value ? model : make).focus();
}

function updateConsumptionUnits() {
    var unit = document.getElementById('avFuel').value === 'electrico' ? 'kWh/100km' : 'L/100km';
    document.querySelectorAll('#addVehicleForm .unit-label').forEach(function(el) { el.textContent = unit; });
}

function numberOrNull(id) {
    var v = document.getElementById(id).value.trim().replace(',', '.');
    return v === '' ? null : Number(v);
}

function submitAddVehicle() {
    clearFormErrors();
    var payload = {
        make: document.getElementById('avMake').value,
        model: document.getElementById('avModel').value,
        version: document.getElementById('avVersion').value,
        year: numberOrNull('avYear'),
        fuel: document.getElementById('avFuel').value,
        transmission: document.getElementById('avTransmission').value,
        combined: numberOrNull('avCombined'),
        city: numberOrNull('avCity'),
        highway: numberOrNull('avHighway')
    };

    var button = document.getElementById('btnSubmitAddVehicle');
    button.disabled = true;
    showFormMessage('Guardando...', 'info');

    fetch('/api/vehicles/custom', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(payload)
    })
        .then(function(r) {
            return r.json().catch(function() { return {}; }).then(function(body) { return { status: r.status, body: body }; });
        })
        .then(function(res) {
            button.disabled = !addVehicleEnabled;
            if (res.status === 201) {
                showFormMessage('¡Guardado! Ya aparece en el buscador.', 'success');
                document.getElementById('addVehicleForm').reset();
                updateConsumptionUnits();
                selectVehicle(res.body);
                runSearch();
            } else if (res.status === 400 && res.body.errors) {
                Object.keys(res.body.errors).forEach(function(field) {
                    var el = document.querySelector('#addVehicleForm .field-error[data-for="' + field + '"]');
                    if (el) el.textContent = res.body.errors[field];
                });
                showFormMessage('Revisa los campos marcados.', 'error');
            } else if (res.status === 409 && res.body.vehicle) {
                showFormMessage('Ese coche ya estaba guardado. Te lo mostramos.', 'info');
                selectVehicle(res.body.vehicle);
            } else {
                showFormMessage(res.body.message || 'No se pudo guardar el coche. Inténtalo más tarde.', 'error');
            }
        })
        .catch(function() {
            button.disabled = !addVehicleEnabled;
            showFormMessage('Error de conexión con el servidor.', 'error');
        });
}

function clearFormErrors() {
    document.querySelectorAll('#addVehicleForm .field-error').forEach(function(el) { el.textContent = ''; });
}

function showFormMessage(text, kind) {
    var el = document.getElementById('addVehicleMessage');
    el.textContent = text;
    el.className = 'form-message' + (kind ? ' ' + kind : '');
    el.style.display = text ? 'block' : 'none';
}

// ---------- Utilidades

function engineText(v) {
    return [v.displacement ? v.displacement + 'L' : '', v.cylinders ? v.cylinders + ' cil.' : '']
        .filter(Boolean).join(' ');
}

function powerText(v) {
    return v.powerKw ? v.powerKw + ' kW (' + Math.round(v.powerKw * 1.35962) + ' CV)' : '';
}

/** kWh/100km: el dato europeo (Wh/km) si existe; si no, a partir de los MPGe de la EPA. */
function kwhPer100km(v, mpge) {
    if (v.electricWhPerKm && mpge === v.combinedMpg) return v.electricWhPerKm / 10;
    return mpge > 0 ? 2094.4 / mpge : 0;   // 33,705 kWh/galón · 62,137 mi/100km
}

function isElectric(v) {
    return v.fuelType1 === 'Electricity';
}

function lPer100(mpg) {
    return mpg > 0 ? (235.215 / mpg).toFixed(1) : '-';
}

function normalizeText(s) {
    return (s || '').normalize('NFD').replace(/[̀-ͯ]/g, '').toLowerCase();
}
