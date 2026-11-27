package com.fuelcalculator.service;

import com.fuelcalculator.model.VehicleData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Coches del mercado europeo a partir de la guía oficial de consumo del Reino Unido
 * (Vehicle Certification Agency, https://carfueldata.vehicle-certification-agency.gov.uk).
 * <p>
 * Publica un CSV por año con el consumo WLTP por fases (baja, media, alta y extra alta), lo que
 * permite estimar ciudad y carretera. Opel aparece como Vauxhall (en Reino Unido se vende con
 * esa marca, pero son los mismos coches), y Cupra dentro de SEAT.
 */
@Component
public class UkCatalogClient {

    private static final Logger log = LoggerFactory.getLogger(UkCatalogClient.class);

    static final int ID_OFFSET = 20_000_000;

    private static final Charset CSV_CHARSET = Charset.forName("windows-1252");
    private static final double KM_PER_MILE = 1.60934;
    private static final double L100KM_TO_MPG = 235.215;
    private static final double KWH_PER_GALLON_EQ = 33.705;

    /** Marcas tal como las escribe la VCA -> nombre habitual. */
    private static final Map<String, String> MAKES = Map.ofEntries(
            Map.entry("VAUXHALL", "Opel"),
            Map.entry("MGMOTORSUK", "MG"),
            Map.entry("BENTLEYMOTORS", "Bentley"),
            Map.entry("ASTONMARTINLAGONDA", "Aston Martin"),
            Map.entry("CHRYSLERJEEP", "Jeep"),
            Map.entry("MORGANMOTORCOMPANY", "Morgan"),
            Map.entry("INEOSAUTOMOTIVELTD", "Ineos"),
            Map.entry("KGMUKMOTORSLTD", "KGM"),
            Map.entry("SMARTUKAUTOMOTIVELTD", "Smart"),
            Map.entry("MCLAREN", "McLaren"));

    /** "All New Sandero", "New ID.7" -> "Sandero", "ID.7". */
    private static final Pattern NEW_PREFIX = Pattern.compile("^(all\\s+)?new\\s+", Pattern.CASE_INSENSITIVE);
    /** Palabras de solo letras en mayúsculas y largas ("ASTRA", "MOKKA"); las cortas (GTI, GR, AMG) se respetan. */
    private static final Pattern SHOUTED_WORD = Pattern.compile("\\b[A-Z]{4,}\\b");

    /** "MY25", "(MY26)", "- MY25"... (año-modelo, ya está en el año del vehículo). */
    private static final Pattern MODEL_YEAR = Pattern.compile("\\s*[-(]*\\s*\\bMY\\s?\\d{2}\\b\\)?", Pattern.CASE_INSENSITIVE);

    private final HttpClient http = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(Duration.ofSeconds(30))
            .build();

    private final boolean enabled;
    private final Map<Integer, String> urlsByYear;
    private final Path cacheDir;
    private final Duration maxAge;

    public UkCatalogClient(@Value("${uk.data.enabled:true}") boolean enabled,
                           @Value("${uk.data.urls}") List<String> urls,
                           @Value("${vehicles.data.cache-dir}") String cacheDir,
                           @Value("${vehicles.data.max-age-days:30}") int maxAgeDays) {
        this.enabled = enabled;
        this.urlsByYear = new HashMap<>();
        // Formato: "2025|https://...zip"
        for (String entry : urls) {
            String[] parts = entry.trim().split("\\|", 2);
            if (parts.length == 2) {
                urlsByYear.put(Integer.parseInt(parts[0].trim()), parts[1].trim());
            }
        }
        this.cacheDir = Path.of(cacheDir);
        this.maxAge = Duration.ofDays(maxAgeDays);
    }

    public boolean isEnabled() {
        return enabled;
    }

    public List<VehicleData> load(Set<String> knownMakes) {
        Map<String, String> makeIndex = knownMakes.stream()
                .collect(Collectors.toMap(EuropeanCatalogClient::key, m -> m, (a, b) -> a));
        List<VehicleData> vehicles = new ArrayList<>();
        int[] nextId = {ID_OFFSET};
        urlsByYear.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(e -> {
            try {
                Path zip = ensureFile(e.getKey(), e.getValue());
                List<VehicleData> year = readZip(zip, e.getKey(), makeIndex);
                for (VehicleData v : year) {
                    v.setId(++nextId[0]);
                }
                vehicles.addAll(year);
                log.info("Guía de consumo del Reino Unido {}: {} versiones", e.getKey(), year.size());
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } catch (Exception ex) {
                log.warn("No se pudo cargar la guía del Reino Unido {} ({})", e.getKey(), ex.getMessage());
            }
        });
        return vehicles;
    }

    private Path ensureFile(int year, String url) throws IOException, InterruptedException {
        Path file = cacheDir.resolve("vca-" + year + ".zip");
        if (Files.exists(file) && Files.getLastModifiedTime(file).toInstant().isAfter(Instant.now().minus(maxAge))) {
            return file;
        }
        Files.createDirectories(cacheDir);
        Path partial = file.resolveSibling(file.getFileName() + ".part");
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMinutes(2)).GET().build();
            HttpResponse<Path> response = http.send(request, HttpResponse.BodyHandlers.ofFile(partial));
            if (response.statusCode() != 200) {
                throw new IOException("HTTP " + response.statusCode());
            }
            Files.move(partial, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            Files.deleteIfExists(partial);
            if (!Files.exists(file)) throw e;
            log.warn("No se pudo actualizar la guía del Reino Unido {} ({}); se usa la copia en caché", year, e.getMessage());
        }
        return file;
    }

    private static List<VehicleData> readZip(Path zip, int year, Map<String, String> makeIndex) throws IOException {
        try (InputStream in = Files.newInputStream(zip); ZipInputStream zis = new ZipInputStream(in)) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (entry.getName().toLowerCase(Locale.ROOT).endsWith(".csv")) {
                    return parse(new BufferedReader(new InputStreamReader(zis, CSV_CHARSET)), year, makeIndex);
                }
            }
        }
        throw new IOException("El ZIP no contiene ningún CSV");
    }

    // ------------------------------------------------------------------ CSV

    static List<VehicleData> parse(BufferedReader reader, int year, Map<String, String> makeIndex) throws IOException {
        String headerLine = reader.readLine();
        if (headerLine == null) return List.of();
        List<String> header = VehicleCsvParser.parseLine(headerLine.replace("﻿", ""));
        Map<String, Integer> index = new HashMap<>();
        for (int i = 0; i < header.size(); i++) {
            // Los nombres de columna cambian de mayúsculas según el año ("wh/km" / "Wh/km")
            index.putIfAbsent(header.get(i).trim().toLowerCase(Locale.ROOT), i);
        }

        List<VehicleData> vehicles = new ArrayList<>();
        // La guía repite versiones idénticas (p. ej. una fila por tamaño de llanta con el mismo consumo)
        Set<String> seen = new java.util.HashSet<>();
        String line;
        while ((line = reader.readLine()) != null) {
            if (line.isBlank()) continue;
            Row row = new Row(VehicleCsvParser.parseLine(line), index);
            VehicleData v = toVehicle(row, year, makeIndex);
            if (v != null && seen.add(String.join("|", v.getMake(), v.getModel(), String.valueOf(v.getVersion()),
                    String.valueOf(v.getTransmission()), String.valueOf(v.getCombinedMpg()),
                    String.valueOf(v.getCityMpg()), String.valueOf(v.getHighwayMpg())))) {
                vehicles.add(v);
            }
        }
        return vehicles;
    }

    private static VehicleData toVehicle(Row row, int year, Map<String, String> makeIndex) {
        String rawMake = row.text("manufacturer");
        String rawModel = row.text("model");
        if (rawMake == null || rawModel == null) return null;

        String make = make(rawMake, makeIndex);
        String model = MODEL_YEAR.matcher(rawModel).replaceAll("").trim();
        // Cupra aparece dentro de SEAT: "CUPRA Formentor"
        if (model.toUpperCase(Locale.ROOT).startsWith("CUPRA ")) {
            make = "Cupra";
            model = model.substring(6);
        }
        model = EuropeanCatalogClient.cleanModel(NEW_PREFIX.matcher(model).replaceFirst(""), make);
        model = SHOUTED_WORD.matcher(model).replaceAll(m -> m.group().charAt(0) + m.group().substring(1).toLowerCase(Locale.ROOT));
        if (model.isEmpty()) return null;

        VehicleData v = new VehicleData();
        v.setSource("VCA");
        v.setYear(year);
        v.setMake(make);
        v.setModel(model);
        v.setBaseModel(model);
        String version = row.text("description");
        v.setVersion(version == null ? null : version.replaceAll("\\s+", " ").trim());
        if ("VAUXHALL".equalsIgnoreCase(rawMake.trim())) {
            v.setOriginalMake("Vauxhall");
        }

        String transmission = row.text("transmission");
        v.setTransmission(transmission == null || transmission.equalsIgnoreCase("N/A") ? null : transmission);
        int cc = (int) row.number("engine capacity");
        if (cc > 0) {
            v.setDisplacement(String.format(Locale.ROOT, "%.1f", cc / 1000.0));
        }
        v.setPowerKw((int) Math.round(row.number("engine power (kw)")));

        String fuel = row.text("fuel type");
        String powertrain = row.text("powertrain");
        boolean electric = powertrain != null && powertrain.toUpperCase(Locale.ROOT).contains("BEV")
                || "Electricity".equalsIgnoreCase(fuel);
        boolean plugIn = powertrain != null && powertrain.toUpperCase(Locale.ROOT).contains("PHEV");
        v.setFuelType(fuel);
        v.setFuelType1(fuelType1(fuel, electric));

        if (electric) {
            double whKm = row.number("wh/km");
            if (whKm <= 0) return null;
            double mpge = round1(KWH_PER_GALLON_EQ / (whKm / 1000.0 * KM_PER_MILE));
            v.setCityMpg(mpge);
            v.setHighwayMpg(mpge);
            v.setCombinedMpg(mpge);
            v.setElectricWhPerKm(Math.round(whKm));
            double rangeKm = row.number("maximum range (km)");
            if (rangeKm > 0) v.setEvRangeMiles((int) Math.round(rangeKm / KM_PER_MILE));
        } else {
            double low = row.number("wltp metric low");
            double medium = row.number("wltp metric medium");
            double high = row.number("wltp metric high");
            double extraHigh = row.number("wltp metric extra high");
            double combined = row.number("wltp metric combined");
            double weighted = row.number("wltp metric combined (weighted)");
            if (combined <= 0 && weighted <= 0) return null;
            // Ciudad = fases baja y media; carretera = alta y extra alta (sin batería en los enchufables)
            double city = average(low, medium, combined);
            double highway = average(high, extraHigh, combined);
            v.setCityMpg(toMpg(city));
            v.setHighwayMpg(toMpg(highway));
            // En los enchufables el dato oficial es el ponderado (contando la parte eléctrica)
            v.setCombinedMpg(toMpg(plugIn && weighted > 0 ? weighted : combined));
            double co2 = plugIn && row.number("wltp co2 weighted") > 0 ? row.number("wltp co2 weighted") : row.number("wltp co2");
            v.setCo2Emissions(co2 * KM_PER_MILE);
            if (plugIn) {
                double evRange = row.number("equivalent all electric range km");
                if (evRange > 0) v.setEvRangeMiles((int) Math.round(evRange / KM_PER_MILE));
            }
        }

        VehicleCategories.applyUk(v, fuel, powertrain);
        return v;
    }

    private static String make(String raw, Map<String, String> makeIndex) {
        String k = EuropeanCatalogClient.key(raw);
        if (MAKES.containsKey(k)) return MAKES.get(k);
        return EuropeanCatalogClient.canonicalMake(raw, makeIndex);
    }

    private static String fuelType1(String fuel, boolean electric) {
        if (electric) return "Electricity";
        String f = fuel == null ? "" : fuel.toLowerCase(Locale.ROOT);
        if (f.contains("diesel")) return "Diesel";
        if (f.contains("lpg")) return "Gasoline";   // bifuel: el consumo publicado es con gasolina
        if (f.contains("petrol")) return "Gasoline";
        return fuel;
    }

    private static double average(double a, double b, double fallback) {
        if (a > 0 && b > 0) return (a + b) / 2;
        if (a > 0) return a;
        if (b > 0) return b;
        return fallback;
    }

    private static double toMpg(double l100) {
        return l100 > 0 ? round1(L100KM_TO_MPG / l100) : 0;
    }

    private static double round1(double x) {
        return Math.round(x * 10) / 10.0;
    }

    private record Row(List<String> fields, Map<String, Integer> index) {

        String text(String column) {
            Integer i = index.get(column);
            if (i == null || i >= fields.size()) return null;
            String value = fields.get(i).trim();
            return value.isEmpty() ? null : value;
        }

        double number(String column) {
            String value = text(column);
            if (value == null) return 0;
            try {
                return Double.parseDouble(value.replace(",", ""));
            } catch (NumberFormatException e) {
                return 0;
            }
        }
    }
}
