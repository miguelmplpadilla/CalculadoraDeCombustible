package com.fuelcalculator.controller;

import com.fuelcalculator.model.SearchCriteria;
import com.fuelcalculator.model.UserVehicleRequest;
import com.fuelcalculator.model.SearchResponse;
import com.fuelcalculator.model.VehicleData;
import com.fuelcalculator.service.VehicleCatalogService;
import com.fuelcalculator.service.VehicleCatalogService.CatalogNotReadyException;
import com.fuelcalculator.userdata.UserVehicleService;
import com.fuelcalculator.userdata.UserVehicleService.DuplicateVehicleException;
import com.fuelcalculator.userdata.UserVehicleService.InvalidVehicleException;
import com.fuelcalculator.userdata.UserVehicleService.NotConfiguredException;
import com.fuelcalculator.userdata.UserVehicleService.StorageException;
import com.fuelcalculator.userdata.UserVehicleService.TooManyRequestsException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Controller
public class VehicleController {

    private static final int DEFAULT_PAGE_SIZE = 20;

    private final VehicleCatalogService catalog;
    private final UserVehicleService userVehicles;

    @Value("${google.maps.api-key}")
    private String googleMapsApiKey;

    public VehicleController(VehicleCatalogService catalog, UserVehicleService userVehicles) {
        this.catalog = catalog;
        this.userVehicles = userVehicles;
    }

    @GetMapping("/")
    public String index(Model model) {
        model.addAttribute("googleMapsApiKey", googleMapsApiKey);
        return "index";
    }

    /**
     * Búsqueda con texto libre y filtros. Los filtros de selección múltiple se repiten:
     * {@code /api/vehicles/search?q=corolla&yearFrom=2015&fuel=Híbrido&make=Toyota&make=Lexus}
     */
    @GetMapping("/api/vehicles/search")
    @ResponseBody
    public SearchResponse search(@RequestParam MultiValueMap<String, String> params) {
        // Se lee como MultiValueMap porque algunos valores llevan comas y Spring los partiría
        Map<String, Set<String>> selected = new HashMap<>();
        for (String key : VehicleCatalogService.FACETS.keySet()) {
            List<String> values = params.get(key);
            if (values == null) continue;
            Set<String> clean = values.stream().filter(v -> v != null && !v.isBlank()).collect(Collectors.toSet());
            if (!clean.isEmpty()) selected.put(key, clean);
        }

        Integer size = parseInt(params.getFirst("size"));
        Integer page = parseInt(params.getFirst("page"));
        SearchCriteria criteria = new SearchCriteria(
                params.getFirst("q"),
                parseInt(params.getFirst("yearFrom")),
                parseInt(params.getFirst("yearTo")),
                parseDouble(params.getFirst("maxConsumption")),
                selected,
                params.getFirst("sort"),
                page == null ? 0 : page,
                size == null ? DEFAULT_PAGE_SIZE : size);
        return catalog.search(criteria);
    }

    @GetMapping("/api/vehicles/{id}")
    @ResponseBody
    public ResponseEntity<VehicleData> getVehicle(@PathVariable int id) {
        return ResponseEntity.of(catalog.findById(id));
    }

    /** Si se pueden añadir coches (Firestore configurado). */
    @GetMapping("/api/vehicles/custom/status")
    @ResponseBody
    public Map<String, Boolean> customVehicleStatus() {
        return Map.of("enabled", userVehicles.isEnabled());
    }

    /** Añade un coche que no está en el catálogo. Responde 201 con el coche, o 400 con los errores por campo. */
    @PostMapping("/api/vehicles/custom")
    @ResponseBody
    public ResponseEntity<VehicleData> addCustomVehicle(@RequestBody UserVehicleRequest request, HttpServletRequest http) {
        return ResponseEntity.status(HttpStatus.CREATED).body(userVehicles.submit(request, http.getRemoteAddr()));
    }

    @ExceptionHandler(InvalidVehicleException.class)
    @ResponseBody
    public ResponseEntity<Map<String, Object>> invalidVehicle(InvalidVehicleException e) {
        return ResponseEntity.badRequest().body(Map.of("errors", e.getErrors()));
    }

    @ExceptionHandler(DuplicateVehicleException.class)
    @ResponseBody
    public ResponseEntity<Map<String, Object>> duplicateVehicle(DuplicateVehicleException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(Map.of("message", e.getMessage(), "vehicle", e.getExisting()));
    }

    @ExceptionHandler(TooManyRequestsException.class)
    @ResponseBody
    public ResponseEntity<Map<String, String>> tooManyRequests(TooManyRequestsException e) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(Map.of("message", e.getMessage()));
    }

    @ExceptionHandler(NotConfiguredException.class)
    @ResponseBody
    public ResponseEntity<Map<String, String>> notConfigured(NotConfiguredException e) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("message", e.getMessage()));
    }

    @ExceptionHandler(StorageException.class)
    @ResponseBody
    public ResponseEntity<Map<String, String>> storageError(StorageException e) {
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(Map.of("message", e.getMessage()));
    }

    @ExceptionHandler(CatalogNotReadyException.class)
    @ResponseBody
    public ResponseEntity<Map<String, String>> catalogNotReady(CatalogNotReadyException e) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(Map.of("status", e.isFailed() ? "error" : "loading", "message", e.getMessage()));
    }

    private static Integer parseInt(String s) {
        try {
            return s == null || s.isBlank() ? null : Integer.valueOf(s.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Double parseDouble(String s) {
        try {
            return s == null || s.isBlank() ? null : Double.valueOf(s.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
