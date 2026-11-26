function showLoading() {
    document.getElementById('loading').style.display = 'flex';
}

function hideLoading() {
    document.getElementById('loading').style.display = 'none';
}

function resetSelect(selectId, placeholder) {
    const select = document.getElementById(selectId);
    select.innerHTML = '<option value="">' + placeholder + '</option>';
    select.disabled = true;
}

function populateSelect(selectId, items, placeholder) {
    const select = document.getElementById(selectId);
    select.innerHTML = '<option value="">' + placeholder + '</option>';
    items.forEach(function(item) {
        const option = document.createElement('option');
        option.value = item.value;
        option.textContent = item.text;
        select.appendChild(option);
    });
    select.disabled = false;
}

function clearSelectedVehicle() {
    window.selectedVehicle = null;
    var routeContent = document.getElementById('routeContent');
    var vehicleMsg = document.getElementById('vehicleRequiredMsg');
    if (routeContent) routeContent.style.display = 'none';
    if (vehicleMsg) vehicleMsg.style.display = 'block';
}

function loadMakes() {
    const year = document.getElementById('year').value;
    resetSelect('make', '-- Selecciona una marca --');
    resetSelect('model', '-- Selecciona un modelo --');
    resetSelect('options', '-- Selecciona una versión --');
    document.getElementById('results').style.display = 'none';
    clearSelectedVehicle();

    if (!year) return;

    showLoading();
    fetch('/api/makes?year=' + encodeURIComponent(year))
        .then(function(r) { return r.json(); })
        .then(function(data) {
            populateSelect('make', data, '-- Selecciona una marca --');
            hideLoading();
        })
        .catch(function() { hideLoading(); });
}

function loadModels() {
    const year = document.getElementById('year').value;
    const make = document.getElementById('make').value;
    resetSelect('model', '-- Selecciona un modelo --');
    resetSelect('options', '-- Selecciona una versión --');
    document.getElementById('results').style.display = 'none';
    clearSelectedVehicle();

    if (!make) return;

    showLoading();
    fetch('/api/models?year=' + encodeURIComponent(year) + '&make=' + encodeURIComponent(make))
        .then(function(r) { return r.json(); })
        .then(function(data) {
            populateSelect('model', data, '-- Selecciona un modelo --');
            hideLoading();
        })
        .catch(function() { hideLoading(); });
}

function loadOptions() {
    const year = document.getElementById('year').value;
    const make = document.getElementById('make').value;
    const model = document.getElementById('model').value;
    resetSelect('options', '-- Selecciona una versión --');
    document.getElementById('results').style.display = 'none';
    clearSelectedVehicle();

    if (!model) return;

    showLoading();
    fetch('/api/options?year=' + encodeURIComponent(year)
        + '&make=' + encodeURIComponent(make)
        + '&model=' + encodeURIComponent(model))
        .then(function(r) { return r.json(); })
        .then(function(data) {
            populateSelect('options', data, '-- Selecciona una versión --');
            hideLoading();
        })
        .catch(function() { hideLoading(); });
}

function loadVehicleData() {
    const vehicleId = document.getElementById('options').value;
    document.getElementById('results').style.display = 'none';

    if (!vehicleId) return;

    showLoading();
    fetch('/api/vehicle?vehicleId=' + encodeURIComponent(vehicleId))
        .then(function(r) { return r.json(); })
        .then(function(v) {
            document.getElementById('vehicleName').textContent =
                v.year + ' ' + v.make + ' ' + v.model;
            document.getElementById('vehicleClass').textContent = v.vehicleClass || '-';
            document.getElementById('engine').textContent =
                (v.displacement ? v.displacement + 'L' : '') +
                (v.cylinders ? ' ' + v.cylinders + ' cil.' : '');
            document.getElementById('transmission').textContent = v.transmission || '-';
            document.getElementById('drive').textContent = v.drive || '-';
            document.getElementById('fuelType').textContent = v.fuelType1 || v.fuelType || '-';

            document.getElementById('cityMpg').textContent = v.cityMpg + ' MPG';
            document.getElementById('hwyMpg').textContent = v.highwayMpg + ' MPG';
            document.getElementById('combMpg').textContent = v.combinedMpg + ' MPG';

            var cityL = v.cityMpg > 0 ? (235.215 / v.cityMpg).toFixed(1) : '-';
            var hwyL = v.highwayMpg > 0 ? (235.215 / v.highwayMpg).toFixed(1) : '-';
            var combL = v.combinedMpg > 0 ? (235.215 / v.combinedMpg).toFixed(1) : '-';

            document.getElementById('cityLkm').textContent = cityL + ' L/100km';
            document.getElementById('hwyLkm').textContent = hwyL + ' L/100km';
            document.getElementById('combLkm').textContent = combL + ' L/100km';

            var co2gpmi = v.co2Emissions || 0;
            var co2gpkm = (co2gpmi / 1.60934).toFixed(0);
            document.getElementById('co2').textContent = co2gpkm;

            document.getElementById('results').style.display = 'block';

            // Store vehicle globally for route consumption calculation
            window.selectedVehicle = {
                name: v.year + ' ' + v.make + ' ' + v.model,
                cityMpg: v.cityMpg,
                highwayMpg: v.highwayMpg,
                combinedMpg: v.combinedMpg,
                fuelType: v.fuelType1 || v.fuelType || '',
                cityLper100km: v.cityMpg > 0 ? 235.215 / v.cityMpg : 0,
                highwayLper100km: v.highwayMpg > 0 ? 235.215 / v.highwayMpg : 0,
                combinedLper100km: v.combinedMpg > 0 ? 235.215 / v.combinedMpg : 0
            };

            // Show route panel
            var routeContent = document.getElementById('routeContent');
            var vehicleMsg = document.getElementById('vehicleRequiredMsg');
            if (routeContent) routeContent.style.display = 'block';
            if (vehicleMsg) vehicleMsg.style.display = 'none';

            hideLoading();
        })
        .catch(function() { hideLoading(); });
}
