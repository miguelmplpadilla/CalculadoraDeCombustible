package com.fuelcalculator.service;

import com.fuelcalculator.model.SearchCriteria;
import com.fuelcalculator.model.SearchResponse;
import com.fuelcalculator.model.SearchResponse.FacetCount;
import com.fuelcalculator.model.VehicleData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.text.Normalizer;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Catálogo de vehículos en memoria, con dos fuentes:
 * <ul>
 *   <li>fueleconomy.gov (EPA): coches de EE.UU., ~50.000 versiones desde 1984.</li>
 *   <li>Agencia Europea de Medio Ambiente (EEA): coches matriculados en Europa desde 2021,
 *       con cuántos se matricularon en España. Se priorizan en los resultados.</li>
 * </ul>
 * Además, la guía oficial de consumo del Reino Unido (VCA) aporta coches del mercado europeo
 * con consumo por fases; cuando la EEA tiene el mismo modelo, se usa el de la EEA.
 * <p>
 * Al arrancar carga los datos (o reutiliza la copia en caché) en segundo plano. Si la EEA no
 * responde, el buscador funciona con el resto de fuentes y se reintenta cada cierto tiempo.
 * Las búsquedas combinan texto libre con filtros; cada filtro devuelve el recuento de resultados
 * que tendría cada valor teniendo en cuenta el resto de filtros activos.
 */
@Service
public class VehicleCatalogService {

    private static final Logger log = LoggerFactory.getLogger(VehicleCatalogService.class);

    /** Filtros de selección múltiple, en el orden en que se muestran. */
    public static final Map<String, Function<VehicleData, String>> FACETS = facets();

    private static final Pattern DIACRITICS = Pattern.compile("\\p{M}+");
    private static final int MAX_PAGE_SIZE = 100;

    private final EuropeanCatalogClient europe;
    private final UkCatalogClient uk;
    private final Duration europeRetry;
    private final URI dataUrl;
    private final Path cacheFile;
    private final Duration maxAge;

    private volatile List<Entry> entries;
    /** Catálogo oficial (EPA, VCA, EEA) y coches añadidos por los usuarios, por separado. */
    private volatile List<Entry> officialEntries;
    private final List<Entry> userEntries = new ArrayList<>();
    private volatile Set<String> officialMakes = Set.of();
    private volatile List<String> officialNames = List.of();
    private volatile int officialVersion;
    private volatile String loadError;
    private int yearMin;
    private int yearMax;

    private volatile int europeanCount;

    public VehicleCatalogService(@Value("${vehicles.data.url}") String dataUrl,
                                 @Value("${vehicles.data.cache-dir}") String cacheDir,
                                 @Value("${vehicles.data.max-age-days:30}") int maxAgeDays,
                                 EuropeanCatalogClient europe,
                                 UkCatalogClient uk,
                                 @Value("${eu.data.retry-minutes:30}") int europeRetryMinutes) {
        this.europe = europe;
        this.uk = uk;
        this.europeRetry = Duration.ofMinutes(europeRetryMinutes);
        this.dataUrl = URI.create(dataUrl);
        this.cacheFile = Path.of(cacheDir, "vehicles.csv.zip");
        this.maxAge = Duration.ofDays(maxAgeDays);
    }

    private static Map<String, Function<VehicleData, String>> facets() {
        Map<String, Function<VehicleData, String>> f = new LinkedHashMap<>();
        f.put("market", VehicleData::getMarket);
        f.put("make", VehicleData::getMake);
        f.put("fuel", VehicleData::getFuelLabel);
        f.put("tech", VehicleData::getTechnology);
        f.put("body", VehicleData::getBodyType);
        f.put("drive", VehicleData::getDriveLabel);
        f.put("trans", VehicleData::getTransmissionType);
        return f;
    }

    // ------------------------------------------------------------------ carga

    @EventListener(ApplicationReadyEvent.class)
    public void loadInBackground() {
        Thread loader = new Thread(this::load, "vehicle-catalog-loader");
        loader.setDaemon(true);
        loader.start();
    }

    private void load() {
        List<VehicleData> usa = loadUsa();
        if (usa == null) {
            return;
        }
        Set<String> knownMakes = usa.stream().map(VehicleData::getMake).filter(m -> m != null).collect(Collectors.toSet());

        List<VehicleData> ukVehicles = List.of();
        if (uk != null && uk.isEnabled()) {
            ukVehicles = uk.load(knownMakes);
            if (!ukVehicles.isEmpty()) {
                List<VehicleData> all = new ArrayList<>(ukVehicles);
                all.addAll(usa);
                setVehicles(all);
                log.info("Guía del Reino Unido añadida: {} versiones (total {})", ukVehicles.size(), all.size());
            }
        }

        if (europe == null || !europe.isEnabled()) {
            return;
        }
        while (true) {
            try {
                List<VehicleData> eu = europe.load(knownMakes);
                List<VehicleData> all = new ArrayList<>(eu);
                all.addAll(withoutModelsIn(ukVehicles, eu));
                all.addAll(usa);
                setVehicles(all);
                log.info("Catálogo europeo añadido: {} versiones (total {})", eu.size(), all.size());
                return;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception e) {
                log.warn("Datos europeos no disponibles ({}); se reintenta en {} min", e.getMessage(), europeRetry.toMinutes());
            }
            try {
                Thread.sleep(europeRetry.toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /** Quita de {@code vehicles} los modelos (marca + modelo + año) que ya están en {@code preferred}. */
    static List<VehicleData> withoutModelsIn(List<VehicleData> vehicles, List<VehicleData> preferred) {
        Set<String> keys = preferred.stream().map(VehicleCatalogService::modelKey).collect(Collectors.toSet());
        return vehicles.stream().filter(v -> !keys.contains(modelKey(v))).toList();
    }

    private static String modelKey(VehicleData v) {
        String model = EuropeanCatalogClient.key(v.getModel() == null ? "" : v.getModel().split(" ")[0]);
        return EuropeanCatalogClient.key(v.getMake()) + "|" + model + "|" + v.getYear();
    }

    /** Carga el catálogo de EE.UU.; devuelve null si falla. */
    private List<VehicleData> loadUsa() {
        try {
            Path zip = ensureDataFile();
            try (InputStream in = Files.newInputStream(zip); ZipInputStream zis = new ZipInputStream(in)) {
                ZipEntry entry;
                while ((entry = zis.getNextEntry()) != null) {
                    if (entry.getName().toLowerCase(Locale.ROOT).endsWith(".csv")) {
                        BufferedReader reader = new BufferedReader(new InputStreamReader(zis, StandardCharsets.UTF_8));
                        List<VehicleData> vehicles = VehicleCsvParser.parse(reader);
                        setVehicles(vehicles);
                        log.info("Catálogo de vehículos cargado: {} vehículos ({}-{})", vehicles.size(), yearMin, yearMax);
                        return vehicles;
                    }
                }
            }
            throw new IOException("El fichero " + zip + " no contiene ningún CSV");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            loadError = "Carga interrumpida";
        } catch (Exception e) {
            loadError = e.getMessage();
            log.error("No se pudo cargar el catálogo de vehículos", e);
        }
        return null;
    }

    private Path ensureDataFile() throws IOException, InterruptedException {
        if (Files.exists(cacheFile)
                && Files.getLastModifiedTime(cacheFile).toInstant().isAfter(Instant.now().minus(maxAge))) {
            return cacheFile;
        }
        try {
            download();
        } catch (IOException e) {
            if (!Files.exists(cacheFile)) {
                throw e;
            }
            log.warn("No se pudo actualizar el catálogo ({}); se usa la copia en caché", e.getMessage());
        }
        return cacheFile;
    }

    private void download() throws IOException, InterruptedException {
        Files.createDirectories(cacheFile.getParent());
        Path partial = cacheFile.resolveSibling(cacheFile.getFileName() + ".part");
        log.info("Descargando catálogo de vehículos desde {}", dataUrl);
        HttpClient client = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(20))
                .build();
        HttpRequest request = HttpRequest.newBuilder(dataUrl).timeout(Duration.ofMinutes(5)).GET().build();
        HttpResponse<Path> response = client.send(request, HttpResponse.BodyHandlers.ofFile(partial));
        if (response.statusCode() != 200) {
            Files.deleteIfExists(partial);
            throw new IOException("La descarga devolvió HTTP " + response.statusCode());
        }
        Files.move(partial, cacheFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    /** Sustituye el catálogo en memoria (también usado por los tests). */
    /** Sustituye el catálogo oficial en memoria (también usado por los tests). Los coches de usuarios se conservan. */
    synchronized void setVehicles(List<VehicleData> vehicles) {
        yearMin = vehicles.stream().mapToInt(VehicleData::getYear).min().orElse(0);
        yearMax = vehicles.stream().mapToInt(VehicleData::getYear).max().orElse(0);
        europeanCount = (int) vehicles.stream().filter(v -> !"EPA".equals(v.getSource())).count();
        officialMakes = vehicles.stream().map(VehicleData::getMake).filter(m -> m != null).collect(Collectors.toUnmodifiableSet());
        officialNames = vehicles.stream()
                .flatMap(v -> java.util.stream.Stream.of(v.getMake(), v.getModel(), v.getOriginalMake()))
                .filter(n -> n != null)
                .distinct()
                .toList();
        officialEntries = vehicles.stream().map(Entry::of).toList();
        officialVersion++;
        rebuildEntries();
        loadError = null;
    }

    /** Añade coches aportados por usuarios (ya validados) sin recalcular el catálogo oficial. */
    public synchronized void addUserVehicles(List<VehicleData> vehicles) {
        vehicles.stream().map(Entry::of).forEach(userEntries::add);
        if (officialEntries != null) rebuildEntries();
    }

    private void rebuildEntries() {
        List<Entry> all = new ArrayList<>(officialEntries.size() + userEntries.size());
        all.addAll(officialEntries);
        all.addAll(userEntries);
        entries = List.copyOf(all);
    }

    /** Marcas del catálogo oficial, para escribir igual las que añaden los usuarios. */
    public Set<String> getOfficialMakes() {
        return officialMakes;
    }

    /** Nombres de marcas y modelos oficiales (para que el filtro de lenguaje no bloquee coches reales). */
    public List<String> getOfficialNames() {
        return officialNames;
    }

    /** Cambia cada vez que se recarga el catálogo oficial. */
    public int getOfficialVersion() {
        return officialVersion;
    }

    public boolean isLoaded() {
        return entries != null;
    }

    // ------------------------------------------------------------------ búsqueda

    /** Número de versiones europeas cargadas (0 si la EEA aún no ha respondido). */
    public int getEuropeanCount() {
        return europeanCount;
    }

    public Optional<VehicleData> findById(int id) {
        return requireEntries().stream().map(Entry::vehicle).filter(v -> v.getId() == id).findFirst();
    }

    public SearchResponse search(SearchCriteria criteria) {
        List<Entry> all = requireEntries();
        List<String> tokens = tokenize(criteria.query());
        Map<String, Set<String>> selected = criteria.selected() == null ? Map.of() : criteria.selected();

        // Texto, años y consumo se aplican a todo; los filtros de selección se combinan después
        List<Entry> base = all.stream().filter(e -> matchesBase(e, criteria, tokens)).toList();

        List<Entry> matches = base.stream()
                .filter(e -> matchesFacets(e, selected, null))
                .sorted(comparator(criteria.sort(), tokens))
                .toList();

        int size = Math.max(1, Math.min(criteria.size(), MAX_PAGE_SIZE));
        int totalPages = (matches.size() + size - 1) / size;
        int page = Math.max(0, Math.min(criteria.page(), Math.max(0, totalPages - 1)));
        List<VehicleData> pageItems = matches.stream()
                .skip((long) page * size)
                .limit(size)
                .map(Entry::vehicle)
                .toList();

        Map<String, List<FacetCount>> facetCounts = new LinkedHashMap<>();
        for (String key : FACETS.keySet()) {
            // Recuento ignorando el propio filtro, para poder ampliar la selección
            Map<String, Long> counts = base.stream()
                    .filter(e -> matchesFacets(e, selected, key))
                    .collect(Collectors.groupingBy(e -> e.facets().get(key), Collectors.counting()));
            selected.getOrDefault(key, Set.of()).forEach(value -> counts.putIfAbsent(value, 0L));
            facetCounts.put(key, counts.entrySet().stream()
                    .map(c -> new FacetCount(c.getKey(), c.getValue()))
                    .sorted(Comparator.comparingLong(FacetCount::count).reversed()
                            .thenComparing(FacetCount::value))
                    .toList());
        }

        return new SearchResponse(matches.size(), page, size, totalPages, pageItems, facetCounts, yearMin, yearMax,
                europeanCount > 0);
    }

    private List<Entry> requireEntries() {
        List<Entry> current = entries;
        if (current == null) {
            throw new CatalogNotReadyException(loadError);
        }
        return current;
    }

    private static boolean matchesBase(Entry e, SearchCriteria c, List<String> tokens) {
        VehicleData v = e.vehicle();
        if (c.yearFrom() != null && v.getYear() < c.yearFrom()) return false;
        if (c.yearTo() != null && v.getYear() > c.yearTo()) return false;
        if (c.maxConsumption() != null) {
            double l100 = v.getCombinedLper100km();
            if (l100 <= 0 || l100 > c.maxConsumption()) return false;
        }
        for (String token : tokens) {
            if (!e.searchText().contains(token)) return false;
        }
        return true;
    }

    private static boolean matchesFacets(Entry e, Map<String, Set<String>> selected, String ignoredKey) {
        for (Map.Entry<String, Set<String>> filter : selected.entrySet()) {
            if (filter.getKey().equals(ignoredKey) || filter.getValue().isEmpty()) continue;
            if (!filter.getValue().contains(e.facets().get(filter.getKey()))) return false;
        }
        return true;
    }

    private static Comparator<Entry> comparator(String sort, List<String> tokens) {
        Comparator<Entry> byYearDesc = Comparator.comparingInt((Entry e) -> e.vehicle().getYear()).reversed();
        Comparator<Entry> byName = Comparator.comparing((Entry e) -> nullToEmpty(e.vehicle().getMake()))
                .thenComparing(e -> nullToEmpty(e.vehicle().getModel()));
        // Menor consumo = más MPG; los que no tienen dato van al final
        Comparator<Entry> byEfficiency = Comparator.comparing((Entry e) -> e.vehicle().getCombinedMpg() <= 0)
                .thenComparing(Comparator.comparingDouble((Entry e) -> e.vehicle().getCombinedMpg()).reversed());

        // España primero, luego el resto de Europa y por último EE.UU.
        Comparator<Entry> byMarket = Comparator.comparingInt(Entry::marketRank);
        Comparator<Entry> byPopularityInSpain = Comparator
                .comparingLong((Entry e) -> e.vehicle().getRegistrationsSpain()).reversed()
                .thenComparing(Comparator.comparingLong((Entry e) -> e.vehicle().getRegistrationsEurope()).reversed());

        return switch (sort == null ? "relevance" : sort) {
            case "popular_es" -> byMarket.thenComparing(byPopularityInSpain).thenComparing(byYearDesc).thenComparing(byName);
            case "year_desc" -> byYearDesc.thenComparing(byName);
            case "year_asc" -> byYearDesc.reversed().thenComparing(byName);
            case "consumption_asc" -> byEfficiency.thenComparing(byYearDesc);
            case "consumption_desc" -> Comparator.comparing((Entry e) -> e.vehicle().getCombinedMpg() <= 0)
                    .thenComparingDouble(e -> e.vehicle().getCombinedMpg())
                    .thenComparing(byYearDesc);
            case "make_asc" -> byName.thenComparing(byYearDesc);
            // A igual relevancia (o sin texto): España > Europa > EE.UU., luego por marca y modelo,
            // y dentro de cada modelo lo más nuevo y lo más matriculado en España primero
            default -> Comparator.comparingInt((Entry e) -> -relevance(e, tokens))
                    .thenComparing(byMarket)
                    .thenComparing(byName)
                    .thenComparing(byYearDesc)
                    .thenComparing(byPopularityInSpain);
        };
    }

    /** Puntúa más las coincidencias exactas de marca y las que empiezan una palabra del modelo. */
    private static int relevance(Entry e, List<String> tokens) {
        int score = 0;
        for (String token : tokens) {
            if (token.equals(e.make())) {
                score += 5;
            } else if (e.modelWords().stream().anyMatch(w -> w.startsWith(token))) {
                score += 3;
            } else {
                score += 1;
            }
        }
        return score;
    }

    static List<String> tokenize(String query) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        return Arrays.stream(normalize(query).split("\\s+")).filter(t -> !t.isEmpty()).toList();
    }

    /** Minúsculas y sin tildes, para que "hibrido" encuentre "Híbrido". */
    static String normalize(String s) {
        return DIACRITICS.matcher(Normalizer.normalize(s, Normalizer.Form.NFD)).replaceAll("").toLowerCase(Locale.ROOT);
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    /** Vehículo con sus datos de búsqueda precalculados. */
    private record Entry(VehicleData vehicle, String searchText, String make, List<String> modelWords,
                         Map<String, String> facets, int marketRank) {

        static Entry of(VehicleData v) {
            Map<String, String> facets = new LinkedHashMap<>();
            FACETS.forEach((key, getter) -> facets.put(key, Optional.ofNullable(getter.apply(v)).orElse(VehicleCategories.UNKNOWN)));

            List<String> parts = new ArrayList<>(List.of(String.valueOf(v.getYear())));
            for (String s : new String[]{v.getMake(), v.getModel(), v.getBaseModel(), v.getVersion(), v.getOriginalMake(), v.getTransmission(),
                    v.getVehicleClass(), v.getFuelType1()}) {
                if (s != null) parts.add(s);
            }
            parts.addAll(facets.values());
            String model = normalize(nullToEmpty(v.getModel()));
            return new Entry(v,
                    normalize(String.join(" ", parts)),
                    normalize(nullToEmpty(v.getMake())),
                    Arrays.asList(model.split("[\\s/-]+")),
                    facets,
                    marketRank(v.getMarket()));
        }

        private static int marketRank(String market) {
            if (VehicleCategories.MARKET_SPAIN.equals(market)) return 0;
            if (VehicleCategories.MARKET_EUROPE.equals(market)) return 1;
            if (VehicleCategories.MARKET_USER.equals(market)) return 2;
            return 3;
        }
    }

    /** El catálogo aún se está cargando o la carga falló. */
    public static class CatalogNotReadyException extends RuntimeException {
        private final boolean failed;

        CatalogNotReadyException(String error) {
            super(error == null ? "El catálogo de vehículos se está cargando" : error);
            this.failed = error != null;
        }

        public boolean isFailed() {
            return failed;
        }
    }
}
