package com.fuelcalculator.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fuelcalculator.model.VehicleData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Coches vendidos en Europa, a partir de los datos oficiales de matriculaciones de la
 * Agencia Europea de Medio Ambiente (EEA, "Monitoring of CO2 emissions from passenger cars").
 * <p>
 * La EEA publica una fila por grupo de matriculaciones (millones de filas por año), así que la
 * consulta SQL ya agrupa por año, marca, modelo, combustible y motor, y cuenta cuántos se
 * matricularon en toda Europa y cuántos en España. El resultado se guarda en caché en disco.
 */
@Component
public class EuropeanCatalogClient {

    private static final Logger log = LoggerFactory.getLogger(EuropeanCatalogClient.class);

    /** Identificadores a partir de este valor = vehículos europeos (los de la EPA son menores). */
    static final int ID_OFFSET = 10_000_000;

    private static final double KM_PER_MILE = 1.60934;
    private static final double L100KM_TO_MPG = 235.215;
    /** kWh por galón equivalente (definición EPA de MPGe). */
    private static final double KWH_PER_GALLON_EQ = 33.705;

    private static final Set<String> UPPERCASE_MAKES = Set.of("BMW", "SEAT", "MG", "DS", "BYD", "MINI", "GMC", "KGM", "XPENG", "NIO");
    private static final Map<String, String> MAKE_ALIASES = Map.of(
            "VW", "Volkswagen",
            "VOLKSWAGENVW", "Volkswagen",
            "MERCEDES", "Mercedes-Benz",
            "MERCEDESAMG", "Mercedes-Benz",
            "LANDROVER", "Land Rover",
            "ROLLSROYCE", "Rolls-Royce",
            "SSANGYONG", "SsangYong");

    private final ObjectMapper json = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    private final HttpClient http = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(Duration.ofSeconds(30))
            .build();

    private final boolean enabled;
    private final String sqlUrl;
    private final List<String> tables;
    private final int minRegistrations;
    private final int pageSize;
    private final Path cacheFile;
    private final Duration maxAge;

    public EuropeanCatalogClient(@Value("${eu.data.enabled:true}") boolean enabled,
                                 @Value("${eu.data.sql-url}") String sqlUrl,
                                 @Value("${eu.data.tables}") List<String> tables,
                                 @Value("${eu.data.min-registrations:20}") int minRegistrations,
                                 @Value("${eu.data.page-size:5000}") int pageSize,
                                 @Value("${vehicles.data.cache-dir}") String cacheDir,
                                 @Value("${vehicles.data.max-age-days:30}") int maxAgeDays) {
        this.enabled = enabled;
        this.sqlUrl = sqlUrl;
        this.tables = tables;
        this.minRegistrations = minRegistrations;
        this.pageSize = pageSize;
        this.cacheFile = Path.of(cacheDir, "eu-vehicles.json");
        this.maxAge = Duration.ofDays(maxAgeDays);
    }

    public boolean isEnabled() {
        return enabled;
    }

    /**
     * Devuelve los vehículos europeos: de la caché si es reciente, si no de la EEA.
     *
     * @param knownMakes marcas de la EPA, para escribir igual las marcas comunes ("Volkswagen", "Mercedes-Benz"...)
     */
    public List<VehicleData> load(Set<String> knownMakes) throws IOException, InterruptedException {
        if (isCacheFresh()) {
            return readCache();
        }
        try {
            List<VehicleData> vehicles = download(knownMakes);
            writeCache(vehicles);
            return vehicles;
        } catch (IOException e) {
            if (Files.exists(cacheFile)) {
                log.warn("No se pudo actualizar el catálogo europeo ({}); se usa la copia en caché", e.getMessage());
                return readCache();
            }
            throw e;
        }
    }

    // ------------------------------------------------------------------ descarga

    private List<VehicleData> download(Set<String> knownMakes) throws IOException, InterruptedException {
        Map<String, String> makeIndex = knownMakes.stream()
                .collect(Collectors.toMap(EuropeanCatalogClient::key, m -> m, (a, b) -> a));

        Map<String, Aggregate> merged = new LinkedHashMap<>();
        for (String table : tables) {
            log.info("Descargando datos europeos de la EEA ({})...", table);
            int rows = 0;
            for (int page = 1; ; page++) {
                List<JsonNode> results = query(aggregationSql(table), page);
                for (JsonNode row : results) {
                    Aggregate.Row r = Aggregate.Row.of(row);
                    if (r == null) continue;
                    String make = canonicalMake(r.make(), makeIndex);
                    String model = cleanModel(r.model(), make);
                    if (model.isEmpty()) continue;
                    String k = String.join("|", String.valueOf(r.year()), key(make), key(model),
                            r.fuel(), r.mode(), String.valueOf(r.engineCc()), String.valueOf(r.powerKw()));
                    merged.computeIfAbsent(k, x -> new Aggregate(make, model, r)).add(r);
                }
                rows += results.size();
                if (results.size() < pageSize) break;
            }
            log.info("  {} filas agregadas de {}", rows, table);
        }

        List<VehicleData> vehicles = new ArrayList<>();
        int id = ID_OFFSET;
        for (Aggregate a : merged.values()) {
            if (a.registrations < minRegistrations) continue;
            vehicles.add(a.toVehicle(++id));
        }
        log.info("Catálogo europeo: {} versiones", vehicles.size());
        return vehicles;
    }

    /**
     * Agrupa las matriculaciones por versión. "r" es el número de matriculaciones de cada fila
     * y "Country" el país (ES = España).
     * <p>
     * El cortafuegos de discodata rechaza (HTTP 403) consultas con CASE WHEN, IS NOT NULL, HAVING
     * u ORDER BY, así que se usa IIF y el filtrado de nulos y mínimos se hace después, en Java.
     */
    static String aggregationSql(String table) {
        return "SELECT [year] AS yr, Mk, Cn, Ft, Fm, [ec (cm3)] AS ec, [ep (KW)] AS ep,"
                + " AVG([Fuel consumption ]) AS fc, AVG([Ewltp (g/km)]) AS co2,"
                + " AVG([z (Wh/km)]) AS z, AVG([Electric range (km)]) AS er,"
                + " SUM(r) AS regs, SUM(IIF(Country = 'ES', r, 0)) AS regsEs"
                + " FROM [CO2Emission].[latest].[" + table + "]"
                + " GROUP BY [year], Mk, Cn, Ft, Fm, [ec (cm3)], [ep (KW)]";
    }

    private List<JsonNode> query(String sql, int page) throws IOException, InterruptedException {
        String url = sqlUrl + "?query=" + URLEncoder.encode(sql, StandardCharsets.UTF_8)
                + "&p=" + page + "&nrOfHits=" + pageSize;
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofMinutes(5))
                .header("Accept", "application/json")
                .GET()
                .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IOException("La EEA devolvió HTTP " + response.statusCode());
        }
        JsonNode body = json.readTree(response.body());
        if (body.hasNonNull("errors") && body.get("errors").size() > 0) {
            throw new IOException("Error en la consulta a la EEA: " + body.get("errors"));
        }
        JsonNode results = body.get("results");
        if (results == null || !results.isArray()) {
            throw new IOException("Respuesta inesperada de la EEA");
        }
        List<JsonNode> rows = new ArrayList<>();
        results.forEach(rows::add);
        return rows;
    }

    // ------------------------------------------------------------------ caché

    private boolean isCacheFresh() throws IOException {
        return Files.exists(cacheFile)
                && Files.getLastModifiedTime(cacheFile).toInstant().isAfter(Instant.now().minus(maxAge));
    }

    private List<VehicleData> readCache() throws IOException {
        return json.readValue(cacheFile.toFile(), new TypeReference<List<VehicleData>>() { });
    }

    private void writeCache(List<VehicleData> vehicles) throws IOException {
        Files.createDirectories(cacheFile.getParent());
        Path partial = cacheFile.resolveSibling(cacheFile.getFileName() + ".part");
        json.writeValue(partial.toFile(), vehicles);
        Files.move(partial, cacheFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    // ------------------------------------------------------------------ normalización

    /** Clave de comparación: mayúsculas y solo letras/números ("Mercedes Benz" = "MERCEDES-BENZ"). */
    static String key(String s) {
        return s == null ? "" : s.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
    }

    static String canonicalMake(String raw, Map<String, String> knownMakes) {
        String k = key(raw);
        if (MAKE_ALIASES.containsKey(k)) return MAKE_ALIASES.get(k);
        if (knownMakes.containsKey(k)) return knownMakes.get(k);
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if (UPPERCASE_MAKES.contains(upper)) return upper;
        return titleCase(upper);
    }

    /** "OPEL CORSA-E" con marca Opel -> "Corsa-E"; "ID.3" y "Prius Plug-in" se mantienen. */
    static String cleanModel(String raw, String make) {
        String model = raw.trim().replaceAll("\\s+", " ");
        String upperModel = model.toUpperCase(Locale.ROOT);
        String upperMake = make.toUpperCase(Locale.ROOT);
        if (upperModel.startsWith(upperMake + " ")) {
            model = model.substring(upperMake.length() + 1);
        }
        // Solo se reescriben los nombres en mayúsculas (EEA); los que ya vienen bien escritos se respetan
        return model.equals(model.toUpperCase(Locale.ROOT)) ? titleCase(model) : model;
    }

    /** Pone en mayúscula la inicial de cada palabra; las que llevan números se dejan en mayúsculas (C3, ID.3, CX-5). */
    static String titleCase(String s) {
        return Arrays.stream(s.trim().split(" "))
                .filter(w -> !w.isEmpty())
                .map(w -> w.chars().anyMatch(Character::isDigit)
                        ? w.toUpperCase(Locale.ROOT)
                        : w.substring(0, 1).toUpperCase(Locale.ROOT) + w.substring(1).toLowerCase(Locale.ROOT))
                .map(EuropeanCatalogClient::capitalizeAfterHyphen)
                .collect(Collectors.joining(" "));
    }

    private static String capitalizeAfterHyphen(String w) {
        StringBuilder sb = new StringBuilder(w);
        for (int i = 1; i < sb.length(); i++) {
            if (sb.charAt(i - 1) == '-') sb.setCharAt(i, Character.toUpperCase(sb.charAt(i)));
        }
        return sb.toString();
    }

    /** Suma de varias filas de la EEA que son la misma versión, con medias ponderadas por matriculaciones. */
    static final class Aggregate {
        final String make;
        final String model;
        final Row first;
        long registrations;
        long registrationsSpain;
        private double fcSum, fcWeight, co2Sum, co2Weight, zSum, zWeight, rangeSum, rangeWeight;

        Aggregate(String make, String model, Row first) {
            this.make = make;
            this.model = model;
            this.first = first;
        }

        void add(Row r) {
            registrations += r.registrations();
            registrationsSpain += r.registrationsSpain();
            long w = Math.max(1, r.registrations());
            if (r.fuelConsumption() > 0) { fcSum += r.fuelConsumption() * w; fcWeight += w; }
            if (r.co2() > 0) { co2Sum += r.co2() * w; co2Weight += w; }
            if (r.electricWhKm() > 0) { zSum += r.electricWhKm() * w; zWeight += w; }
            if (r.electricRangeKm() > 0) { rangeSum += r.electricRangeKm() * w; rangeWeight += w; }
        }

        VehicleData toVehicle(int id) {
            VehicleData v = new VehicleData();
            v.setId(id);
            v.setSource("EEA");
            v.setYear(first.year());
            v.setMake(make);
            v.setModel(model);
            v.setBaseModel(model);
            if (first.engineCc() > 0) {
                v.setDisplacement(String.format(Locale.ROOT, "%.1f", first.engineCc() / 1000.0));
            }
            v.setPowerKw(first.powerKw());
            v.setRegistrationsEurope(registrations);
            v.setRegistrationsSpain(registrationsSpain);

            String fuel = first.fuel();
            boolean electric = fuel.equals("electric");
            v.setFuelType(fuel);
            v.setFuelType1(fuelType1(fuel));
            v.setAtvType(first.mode());

            double l100 = fcWeight > 0 ? fcSum / fcWeight : 0;
            double whKm = zWeight > 0 ? zSum / zWeight : 0;
            double mpg;
            if (electric && whKm > 0) {
                // MPGe = kWh por galón equivalente / kWh por milla
                mpg = KWH_PER_GALLON_EQ / (whKm / 1000.0 * KM_PER_MILE);
            } else {
                mpg = l100 > 0 ? L100KM_TO_MPG / l100 : 0;
            }
            mpg = Math.round(mpg * 10) / 10.0;
            // La EEA solo da el consumo combinado WLTP
            v.setCityMpg(mpg);
            v.setHighwayMpg(mpg);
            v.setCombinedMpg(mpg);
            v.setElectricWhPerKm(whKm > 0 ? Math.round(whKm) : 0);
            v.setCo2Emissions(co2Weight > 0 ? co2Sum / co2Weight * KM_PER_MILE : 0);
            if (rangeWeight > 0) {
                v.setEvRangeMiles((int) Math.round(rangeSum / rangeWeight / KM_PER_MILE));
            }
            VehicleCategories.applyEuropean(v, first.fuel(), first.mode());
            return v;
        }

        /** Equivalente al campo fuelType1 de la EPA (lo usa el planificador de rutas para elegir L o kWh). */
        private static String fuelType1(String fuel) {
            if (fuel.equals("electric")) return "Electricity";
            if (fuel.startsWith("diesel")) return "Diesel";
            if (fuel.startsWith("petrol")) return "Gasoline";
            if (fuel.equals("lpg")) return "LPG";
            if (fuel.startsWith("ng")) return "Natural Gas";
            if (fuel.equals("e85")) return "E85";
            if (fuel.equals("hydrogen")) return "Hydrogen";
            return fuel;
        }

        record Row(int year, String make, String model, String fuel, String mode, int engineCc, int powerKw,
                   double fuelConsumption, double co2, double electricWhKm, double electricRangeKm,
                   long registrations, long registrationsSpain) {

            static Row of(JsonNode n) {
                String make = text(n, "Mk");
                String model = text(n, "Cn");
                int year = (int) num(n, "yr");
                if (make == null || model == null || year == 0) return null;
                String fuel = text(n, "Ft");
                String mode = text(n, "Fm");
                return new Row(year, make, model,
                        fuel == null ? "" : fuel.toLowerCase(Locale.ROOT).trim(),
                        mode == null ? "" : mode.toUpperCase(Locale.ROOT).trim(),
                        (int) num(n, "ec"), (int) num(n, "ep"),
                        num(n, "fc"), num(n, "co2"), num(n, "z"), num(n, "er"),
                        (long) num(n, "regs"), (long) num(n, "regsEs"));
            }

            private static String text(JsonNode n, String field) {
                JsonNode v = n.get(field);
                if (v == null || v.isNull()) return null;
                String s = v.asText().trim();
                return s.isEmpty() ? null : s;
            }

            private static double num(JsonNode n, String field) {
                JsonNode v = n.get(field);
                if (v == null || v.isNull()) return 0;
                if (v.isNumber()) return v.asDouble();
                try {
                    return Double.parseDouble(v.asText().trim());
                } catch (NumberFormatException e) {
                    return 0;
                }
            }
        }
    }
}
