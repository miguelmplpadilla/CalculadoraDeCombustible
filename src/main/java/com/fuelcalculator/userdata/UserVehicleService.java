package com.fuelcalculator.userdata;

import com.fuelcalculator.model.UserVehicleRequest;
import com.fuelcalculator.model.VehicleData;
import com.fuelcalculator.moderation.ContentFilter;
import com.fuelcalculator.service.VehicleCatalogService;
import com.fuelcalculator.service.VehicleCategories;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.Year;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

/**
 * Coches que añaden los usuarios cuando no encuentran el suyo.
 * <p>
 * Antes de guardar en Firestore se valida cada campo (longitud, caracteres permitidos, rangos de año
 * y consumo), se pasa el texto por el {@link ContentFilter} campo a campo y todo junto (para que no se
 * pueda partir una palabra entre marca y modelo), se evitan duplicados y se limita el número de envíos
 * por persona. Los coches guardados se añaden al buscador al momento y al arrancar la aplicación.
 */
@Service
public class UserVehicleService {

    private static final Logger log = LoggerFactory.getLogger(UserVehicleService.class);

    static final int ID_OFFSET = 30_000_000;

    /** Letras (con tildes), números, espacios y . , ' & + - / ( ) ! */
    private static final Pattern ALLOWED_CHARS = Pattern.compile("^[\\p{IsLatin}\\p{N} .,'&+\\-/()!]+$");
    private static final Map<String, String[]> FUELS = Map.of(
            // clave -> {etiqueta combustible, tecnología, fuelType1 (para el planificador de rutas)}
            "gasolina", new String[]{"Gasolina", "Convencional", "Gasoline"},
            "diesel", new String[]{"Diésel", "Convencional", "Diesel"},
            "hibrido", new String[]{"Gasolina", "Híbrido", "Gasoline"},
            "hibrido_enchufable", new String[]{"Gasolina", "Híbrido enchufable", "Gasoline"},
            "electrico", new String[]{"Electricidad", "Eléctrico", "Electricity"},
            "glp", new String[]{"GLP", "Bifuel (GLP)", "Gasoline"});

    // ------------------------------------------------------------------ errores

    /** Errores de validación por campo (make, model, version, year, fuel, transmission, combined, city, highway). */
    public static class InvalidVehicleException extends RuntimeException {
        private final Map<String, String> errors;

        InvalidVehicleException(Map<String, String> errors) {
            super("Datos no válidos: " + errors.keySet());
            this.errors = Map.copyOf(errors);
        }

        public Map<String, String> getErrors() {
            return errors;
        }
    }

    public static class DuplicateVehicleException extends RuntimeException {
        private final VehicleData existing;

        DuplicateVehicleException(VehicleData existing) {
            super("Ese coche ya está guardado");
            this.existing = existing;
        }

        public VehicleData getExisting() {
            return existing;
        }
    }

    public static class TooManyRequestsException extends RuntimeException {
        TooManyRequestsException() {
            super("Has añadido demasiados coches seguidos. Inténtalo más tarde.");
        }
    }

    /** Firestore falló al guardar. */
    public static class StorageException extends RuntimeException {
        StorageException(Throwable cause) {
            super("No se pudo guardar el coche. Inténtalo de nuevo más tarde.", cause);
        }
    }

    public static class NotConfiguredException extends RuntimeException {
        NotConfiguredException() {
            super("Guardar coches nuevos aún no está disponible.");
        }
    }

    // ------------------------------------------------------------------ estado

    private final UserVehicleRepository repository;   // null si Firestore no está configurado
    private final VehicleCatalogService catalog;
    private final ContentFilter filter;
    private final Clock clock;
    private final int maxPerClientPerHour;
    private final int maxGlobalPerHour;

    private final Map<String, VehicleData> byKey = new ConcurrentHashMap<>();
    private final Map<String, Deque<Instant>> recentByClient = new HashMap<>();
    private final Deque<Instant> recentGlobal = new ArrayDeque<>();
    private final AtomicInteger nextId = new AtomicInteger(ID_OFFSET);
    private volatile int filterCatalogVersion = -1;

    @Autowired
    public UserVehicleService(ObjectProvider<UserVehicleRepository> repository,
                              VehicleCatalogService catalog,
                              ContentFilter filter,
                              @Value("${user-vehicles.max-per-client-per-hour:5}") int maxPerClientPerHour,
                              @Value("${user-vehicles.max-global-per-hour:100}") int maxGlobalPerHour) {
        this(repository.getIfAvailable(), catalog, filter, Clock.systemUTC(), maxPerClientPerHour, maxGlobalPerHour);
    }

    UserVehicleService(UserVehicleRepository repository, VehicleCatalogService catalog, ContentFilter filter,
                       Clock clock, int maxPerClientPerHour, int maxGlobalPerHour) {
        this.repository = repository;
        this.catalog = catalog;
        this.filter = filter;
        this.clock = clock;
        this.maxPerClientPerHour = maxPerClientPerHour;
        this.maxGlobalPerHour = maxGlobalPerHour;
    }

    public boolean isEnabled() {
        return repository != null;
    }

    /** Carga los coches ya guardados en Firestore y los añade al buscador. */
    @EventListener(ApplicationReadyEvent.class)
    public void loadSaved() {
        if (repository == null) {
            log.info("Firestore no está configurado: no se pueden añadir coches nuevos (firebase.enabled=false)");
            return;
        }
        Thread loader = new Thread(() -> {
            try {
                List<VehicleData> vehicles = new ArrayList<>();
                for (UserVehicleRepository.StoredVehicle stored : repository.findAll()) {
                    VehicleData v = toVehicle(stored.data(), stored.id());
                    if (byKey.putIfAbsent(key(stored.data()), v) == null) vehicles.add(v);
                }
                catalog.addUserVehicles(vehicles);
                log.info("Coches añadidos por usuarios cargados de Firestore: {}", vehicles.size());
            } catch (Exception e) {
                log.error("No se pudieron leer los coches de usuarios de Firestore", e);
            }
        }, "user-vehicles-loader");
        loader.setDaemon(true);
        loader.start();
    }

    // ------------------------------------------------------------------ alta

    /**
     * Valida, filtra y guarda un coche nuevo.
     *
     * @param clientKey identifica a quien envía (p. ej. su IP) para limitar envíos; no se guarda
     */
    public VehicleData submit(UserVehicleRequest request, String clientKey) {
        if (repository == null) throw new NotConfiguredException();

        UserVehicleRequest clean = validate(request);
        VehicleData existing = byKey.get(key(clean));
        if (existing != null) throw new DuplicateVehicleException(existing);

        reserveSlot(clientKey);
        String id;
        try {
            id = repository.save(clean);
        } catch (Exception e) {
            log.error("No se pudo guardar el coche en Firestore", e);
            throw new StorageException(e);
        }
        VehicleData v = toVehicle(clean, id);
        byKey.put(key(clean), v);
        catalog.addUserVehicles(List.of(v));
        log.info("Coche añadido por un usuario: {} {} {} ({})", clean.make(), clean.model(), clean.year(), id);
        return v;
    }

    /** Comprueba todos los campos y devuelve una copia normalizada; lanza {@link InvalidVehicleException} si algo falla. */
    UserVehicleRequest validate(UserVehicleRequest r) {
        if (r == null) throw new InvalidVehicleException(Map.of("make", "Faltan los datos del coche."));
        refreshFilterAllowList();
        Map<String, String> errors = new LinkedHashMap<>();

        String make = text(r.make(), "make", "La marca", 1, 30, true, errors);
        String model = text(r.model(), "model", "El modelo", 1, 40, true, errors);
        String version = text(r.version(), "version", "La versión", 0, 60, false, errors);

        int maxYear = Year.now(clock).getValue() + 1;
        if (r.year() == null) {
            errors.put("year", "Indica el año.");
        } else if (r.year() < 1950 || r.year() > maxYear) {
            errors.put("year", "El año debe estar entre 1950 y " + maxYear + ".");
        }

        String fuel = r.fuel() == null ? null : r.fuel().trim().toLowerCase(Locale.ROOT);
        if (fuel == null || !FUELS.containsKey(fuel)) {
            errors.put("fuel", "Elige un combustible de la lista.");
        }
        String transmission = r.transmission() == null || r.transmission().isBlank()
                ? null : r.transmission().trim().toLowerCase(Locale.ROOT);
        if (transmission != null && !transmission.equals("manual") && !transmission.equals("automatica")) {
            errors.put("transmission", "Elige manual o automática.");
        }

        boolean electric = "electrico".equals(fuel);
        boolean plugIn = "hibrido_enchufable".equals(fuel);
        String unit = electric ? "kWh/100km" : "L/100km";
        // Los enchufables pueden declarar un combinado muy bajo (cuenta la parte eléctrica)
        double min = electric ? 8 : plugIn ? 0.2 : 1.5;
        double max = electric ? 45 : 30;
        consumption(r.combined(), "combined", true, min, max, unit, errors);
        double minPhase = electric ? 8 : 1.5;
        consumption(r.city(), "city", false, minPhase, max, unit, errors);
        consumption(r.highway(), "highway", false, minPhase, max, unit, errors);

        // Todo junto, para que no se pueda repartir una palabra entre campos ("hijo de" + "puta")
        if (errors.isEmpty()) {
            ContentFilter.Result all = filter.check(String.join(" ", make, model, version == null ? "" : version));
            if (!all.allowed()) errors.put("model", all.reason());
        }
        if (!errors.isEmpty()) throw new InvalidVehicleException(errors);

        return new UserVehicleRequest(canonicalMake(make), model, version, r.year(), fuel, transmission,
                round(r.combined()), round(r.city()), round(r.highway()));
    }

    private String text(String value, String field, String label, int minLength, int maxLength,
                        boolean required, Map<String, String> errors) {
        String v = value == null ? "" : value.strip().replaceAll("\\s+", " ");
        if (v.isEmpty()) {
            if (required) errors.put(field, label + " es obligatorio.");
            return null;
        }
        if (v.length() < minLength || v.length() > maxLength) {
            errors.put(field, label + " debe tener como máximo " + maxLength + " caracteres.");
            return v;
        }
        ContentFilter.Result result = filter.check(v);
        if (!result.allowed()) {
            errors.put(field, result.reason());
            return v;
        }
        if (!ALLOWED_CHARS.matcher(v).matches()) {
            errors.put(field, label + " solo puede tener letras, números, espacios y . , ' & + - / ( ) !");
            return v;
        }
        if (v.chars().noneMatch(Character::isLetterOrDigit)) {
            errors.put(field, label + " debe tener letras o números.");
        }
        return v;
    }

    private static void consumption(Double value, String field, boolean required, double min, double max,
                                    String unit, Map<String, String> errors) {
        if (value == null) {
            if (required) errors.put(field, "Indica el consumo combinado.");
            return;
        }
        if (value.isNaN() || value < min || value > max) {
            errors.put(field, "El consumo debe estar entre " + fmt(min) + " y " + fmt(max) + " " + unit + ".");
        }
    }

    private String canonicalMake(String make) {
        String k = normalizeKey(make);
        for (String official : catalog.getOfficialMakes()) {
            if (normalizeKey(official).equals(k)) return official;
        }
        // Primera letra de cada palabra en mayúscula si viene todo en mayúsculas o minúsculas
        if (make.equals(make.toUpperCase(Locale.ROOT)) || make.equals(make.toLowerCase(Locale.ROOT))) {
            StringBuilder sb = new StringBuilder();
            for (String w : make.toLowerCase(Locale.ROOT).split(" ")) {
                if (sb.length() > 0) sb.append(' ');
                sb.append(w.isEmpty() ? w : Character.toUpperCase(w.charAt(0)) + w.substring(1));
            }
            return sb.toString();
        }
        return make;
    }

    private void refreshFilterAllowList() {
        int version = catalog.getOfficialVersion();
        if (version != filterCatalogVersion) {
            filter.setAllowedWords(catalog.getOfficialNames());
            filterCatalogVersion = version;
        }
    }

    /** Como máximo N altas por persona y M en total por hora. */
    private synchronized void reserveSlot(String clientKey) {
        Instant now = clock.instant();
        Instant cutoff = now.minus(Duration.ofHours(1));
        Deque<Instant> mine = recentByClient.computeIfAbsent(clientKey == null ? "?" : clientKey, k -> new ArrayDeque<>());
        while (!mine.isEmpty() && mine.peekFirst().isBefore(cutoff)) mine.pollFirst();
        while (!recentGlobal.isEmpty() && recentGlobal.peekFirst().isBefore(cutoff)) recentGlobal.pollFirst();
        if (mine.size() >= maxPerClientPerHour || recentGlobal.size() >= maxGlobalPerHour) {
            throw new TooManyRequestsException();
        }
        mine.addLast(now);
        recentGlobal.addLast(now);
        recentByClient.values().removeIf(Deque::isEmpty);
    }

    // ------------------------------------------------------------------ conversión

    VehicleData toVehicle(UserVehicleRequest r, String storedId) {
        String[] fuel = FUELS.getOrDefault(r.fuel(), new String[]{VehicleCategories.UNKNOWN, "Convencional", "Gasoline"});
        boolean electric = "electrico".equals(r.fuel());
        double combined = r.combined() == null ? 0 : r.combined();
        double city = r.city() != null ? r.city() : combined;
        double highway = r.highway() != null ? r.highway() : combined;

        VehicleData v = new VehicleData();
        v.setId(nextId.incrementAndGet());
        v.setSource("USER");
        v.setExternalId(storedId);
        v.setMarket(VehicleCategories.MARKET_USER);
        v.setYear(r.year() == null ? 0 : r.year());
        v.setMake(r.make());
        v.setModel(r.model());
        v.setBaseModel(r.model());
        v.setVersion(r.version());
        v.setFuelLabel(fuel[0]);
        v.setTechnology(fuel[1]);
        v.setFuelType1(fuel[2]);
        v.setFuelType(fuel[0]);
        v.setTransmissionType("manual".equals(r.transmission()) ? "Manual"
                : "automatica".equals(r.transmission()) ? "Automática"
                : electric ? "Automática" : VehicleCategories.UNKNOWN);
        v.setBodyType(VehicleCategories.UNKNOWN);
        v.setDriveLabel(VehicleCategories.UNKNOWN);
        if (electric) {
            // kWh/100km -> MPGe (33,705 kWh por galón equivalente; 62,137 millas cada 100 km)
            v.setCityMpg(round(2094.4 / city));
            v.setHighwayMpg(round(2094.4 / highway));
            v.setCombinedMpg(round(2094.4 / combined));
            v.setElectricWhPerKm(combined * 10);
        } else {
            v.setCityMpg(round(235.215 / city));
            v.setHighwayMpg(round(235.215 / highway));
            v.setCombinedMpg(round(235.215 / combined));
        }
        return v;
    }

    private static String key(UserVehicleRequest r) {
        return String.join("|", normalizeKey(r.make()), normalizeKey(r.model()), normalizeKey(r.version()),
                String.valueOf(r.year()), String.valueOf(r.fuel()));
    }

    private static String normalizeKey(String s) {
        if (s == null) return "";
        return java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9ñ]", "");
    }

    private static Double round(Double x) {
        return x == null ? null : Math.round(x * 10) / 10.0;
    }

    private static double round(double x) {
        return Math.round(x * 10) / 10.0;
    }

    private static String fmt(double x) {
        return x == Math.floor(x) ? String.valueOf((long) x) : String.valueOf(x);
    }
}
