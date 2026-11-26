var map;
var currentPolylines = [];
var currentMarkers = [];
var Route;
var mapInitialized = false;

var darkMapStyles = [
    { elementType: 'geometry', stylers: [{ color: '#1a1a2e' }] },
    { elementType: 'labels.text.stroke', stylers: [{ color: '#1a1a2e' }] },
    { elementType: 'labels.text.fill', stylers: [{ color: '#8888aa' }] },
    { featureType: 'administrative', elementType: 'geometry.stroke', stylers: [{ color: '#302b63' }] },
    { featureType: 'administrative.land_parcel', elementType: 'labels.text.fill', stylers: [{ color: '#6a6a8a' }] },
    { featureType: 'landscape', elementType: 'geometry', stylers: [{ color: '#1e1e3a' }] },
    { featureType: 'poi', elementType: 'geometry', stylers: [{ color: '#24243e' }] },
    { featureType: 'poi', elementType: 'labels.text.fill', stylers: [{ color: '#6a6a8a' }] },
    { featureType: 'poi.park', elementType: 'geometry', stylers: [{ color: '#1a2e1a' }] },
    { featureType: 'road', elementType: 'geometry', stylers: [{ color: '#304060' }] },
    { featureType: 'road', elementType: 'geometry.stroke', stylers: [{ color: '#1a1a2e' }] },
    { featureType: 'road', elementType: 'labels.text.fill', stylers: [{ color: '#8888aa' }] },
    { featureType: 'road.highway', elementType: 'geometry', stylers: [{ color: '#3a4a6a' }] },
    { featureType: 'road.highway', elementType: 'geometry.stroke', stylers: [{ color: '#1a1a2e' }] },
    { featureType: 'transit', elementType: 'geometry', stylers: [{ color: '#24243e' }] },
    { featureType: 'transit.station', elementType: 'labels.text.fill', stylers: [{ color: '#667eea' }] },
    { featureType: 'water', elementType: 'geometry', stylers: [{ color: '#0e0e1a' }] },
    { featureType: 'water', elementType: 'labels.text.fill', stylers: [{ color: '#3a3a5a' }] }
];

async function initMap() {
    // Only load the Routes library at startup; map creation waits until visible
    var routesLib = await google.maps.importLibrary('routes');
    Route = routesLib.Route;
}

function ensureMapInitialized() {
    if (mapInitialized) return;
    var mapEl = document.getElementById('map');
    if (!mapEl || mapEl.offsetParent === null) return; // not visible yet

    map = new google.maps.Map(mapEl, {
        zoom: 6,
        center: { lat: 40.4168, lng: -3.7038 },
        mapId: 'fuel-calculator-dark',
        styles: darkMapStyles
    });
    mapInitialized = true;
}

function clearRouteFromMap() {
    currentPolylines.forEach(function(p) { p.setMap(null); });
    currentPolylines = [];
    currentMarkers.forEach(function(m) { m.map = null; });
    currentMarkers = [];
}

async function calculateRoute() {
    var origin = document.getElementById('origin').value.trim();
    var destination = document.getElementById('destination').value.trim();

    if (!origin || !destination) {
        alert('Por favor, introduce un origen y un destino.');
        return;
    }

    // Initialize map on first use (after routeContent is visible)
    ensureMapInitialized();

    document.getElementById('routeLoading').style.display = 'flex';
    document.getElementById('routeResults').style.display = 'none';
    document.getElementById('btnCalculateRoute').disabled = true;

    try {
        var request = {
            origin: origin,
            destination: destination,
            travelMode: 'DRIVING',
            fields: ['*']
        };

        var response = await Route.computeRoutes(request);
        var routes = response.routes;

        document.getElementById('routeLoading').style.display = 'none';
        document.getElementById('btnCalculateRoute').disabled = false;

        if (!routes || routes.length === 0) {
            alert('No se encontro ruta entre esos dos puntos.');
            return;
        }

        var route = routes[0];

        // Clear previous route
        clearRouteFromMap();

        // Draw polyline on map
        var polylines = route.createPolylines({
            strokeColor: '#667eea',
            strokeWeight: 5,
            strokeOpacity: 0.8
        });
        polylines.forEach(function(polyline) {
            polyline.setMap(map);
        });
        currentPolylines = polylines;

        // Create waypoint markers
        try {
            var markers = await route.createWaypointAdvancedMarkers();
            markers.forEach(function(marker) {
                marker.map = map;
            });
            currentMarkers = markers;
        } catch (e) {
            // AdvancedMarkers may not be available without a valid mapId, skip silently
        }

        // Fit map to route viewport
        if (route.viewport) {
            map.fitBounds(route.viewport);
        }

        // Display route info
        displayRouteInfo(route);

    } catch (err) {
        document.getElementById('routeLoading').style.display = 'none';
        document.getElementById('btnCalculateRoute').disabled = false;
        alert('Error al calcular la ruta: ' + err.message);
    }
}

// Estimate consumption (L/100km or kWh/100km) based on speed
// Interpolates between city (<= 50 km/h) and highway (>= 90 km/h)
function estimateConsumptionRate(speedKmh, vehicle) {
    var cityRate = vehicle.cityLper100km;
    var hwyRate = vehicle.highwayLper100km;

    if (speedKmh <= 50) return cityRate;
    if (speedKmh >= 90) return hwyRate;

    // Linear interpolation between 50 and 90 km/h
    var ratio = (speedKmh - 50) / 40;
    return cityRate + (hwyRate - cityRate) * ratio;
}

function getFuelUnit(fuelType) {
    var ft = (fuelType || '').toLowerCase();
    if (ft.indexOf('electric') !== -1) return 'kWh';
    return 'L';
}

function getFuelLabel(fuelType) {
    var ft = (fuelType || '').toLowerCase();
    if (ft.indexOf('regular') !== -1) return 'Gasolina';
    if (ft.indexOf('premium') !== -1) return 'Gasolina Premium';
    if (ft.indexOf('gasoline') !== -1) return 'Gasolina';
    if (ft.indexOf('diesel') !== -1) return 'Diesel';
    if (ft.indexOf('electric') !== -1) return 'Electrico';
    if (ft.indexOf('natural gas') !== -1 || ft.indexOf('cng') !== -1) return 'GNC';
    if (ft.indexOf('lpg') !== -1 || ft.indexOf('propane') !== -1) return 'GLP';
    if (ft.indexOf('e85') !== -1) return 'E85 (Flex)';
    if (ft.indexOf('hydrogen') !== -1) return 'Hidrogeno';
    return fuelType || 'Combustible';
}

function formatDuration(millis) {
    var totalSeconds = Math.floor(millis / 1000);
    var hours = Math.floor(totalSeconds / 3600);
    var minutes = Math.floor((totalSeconds % 3600) / 60);
    var seconds = totalSeconds % 60;

    if (hours > 0) {
        return hours + ' h ' + minutes + ' min';
    }
    if (minutes > 0) {
        return minutes + ' min ' + (seconds > 0 ? seconds + ' s' : '');
    }
    return seconds + ' s';
}

function displayRouteInfo(route) {
    var vehicle = window.selectedVehicle;
    var unit = vehicle ? getFuelUnit(vehicle.fuelType) : 'L';

    var totalDistanceMeters = route.distanceMeters || 0;
    var totalDurationMillis = route.durationMillis || 0;
    var totalDistanceKm = (totalDistanceMeters / 1000).toFixed(1);
    var totalDurationSec = totalDurationMillis / 1000;

    var avgSpeedKmh = totalDurationSec > 0
        ? ((totalDistanceMeters / 1000) / (totalDurationSec / 3600)).toFixed(1)
        : '0';

    document.getElementById('totalDistance').textContent = totalDistanceKm + ' km';
    document.getElementById('totalDuration').textContent = formatDuration(totalDurationMillis);
    document.getElementById('avgSpeed').textContent = avgSpeedKmh + ' km/h';

    // Build segments table from legs and steps
    var tbody = document.getElementById('segmentsBody');
    tbody.innerHTML = '';
    var stepIndex = 0;
    var totalFuel = 0;

    var legs = route.legs || [];
    legs.forEach(function(leg) {
        var steps = leg.steps || [];
        steps.forEach(function(step) {
            stepIndex++;
            var stepDistMeters = step.distanceMeters || 0;
            var stepDistKm = (stepDistMeters / 1000);

            // Steps only have staticDurationMillis (not durationMillis)
            var stepDurMillis = step.staticDurationMillis || 0;
            var stepDurSec = stepDurMillis / 1000;

            var speedKmh = stepDurSec > 0
                ? (stepDistMeters * 3.6 / stepDurSec)
                : 0;

            // Calculate fuel consumption for this step
            var stepFuel = 0;
            if (vehicle && stepDistKm > 0) {
                var rate = estimateConsumptionRate(speedKmh, vehicle);
                stepFuel = (stepDistKm / 100) * rate;
                totalFuel += stepFuel;
            }

            var instruction = step.instructions || '-';

            var tr = document.createElement('tr');

            var tdNum = document.createElement('td');
            tdNum.textContent = stepIndex;

            var tdInstr = document.createElement('td');
            tdInstr.innerHTML = instruction;

            var tdDist = document.createElement('td');
            tdDist.textContent = stepDistKm.toFixed(2) + ' km';

            var tdTime = document.createElement('td');
            tdTime.textContent = formatDuration(stepDurMillis);

            var tdSpeed = document.createElement('td');
            tdSpeed.textContent = speedKmh.toFixed(1) + ' km/h';
            tdSpeed.className = 'speed-cell';

            var tdFuel = document.createElement('td');
            tdFuel.textContent = stepFuel > 0 ? stepFuel.toFixed(3) + ' ' + unit : '-';
            tdFuel.className = 'fuel-cell';

            tr.appendChild(tdNum);
            tr.appendChild(tdInstr);
            tr.appendChild(tdDist);
            tr.appendChild(tdTime);
            tr.appendChild(tdSpeed);
            tr.appendChild(tdFuel);

            tbody.appendChild(tr);
        });
    });

    // Fuel consumption summary
    if (vehicle) {
        var totalDistNum = parseFloat(totalDistanceKm);
        var avgConsumption = totalDistNum > 0 ? (totalFuel / totalDistNum * 100).toFixed(1) : '0';

        document.getElementById('totalFuel').textContent = totalFuel.toFixed(2) + ' ' + unit;
        document.getElementById('avgConsumption').textContent = avgConsumption + ' ' + unit + '/100km';
        document.getElementById('fuelTypeRoute').textContent = getFuelLabel(vehicle.fuelType);

        // Update badge
        document.getElementById('selectedVehicleBadge').textContent = vehicle.name;
    }

    document.getElementById('routeResults').style.display = 'block';
}
