package com.fuelcalculator.model;

import java.util.List;
import java.util.Map;

/**
 * Resultado de una búsqueda: una página de vehículos y el recuento por cada valor de filtro.
 */
public record SearchResponse(int total,
                             int page,
                             int size,
                             int totalPages,
                             List<VehicleData> results,
                             Map<String, List<FacetCount>> facets,
                             int yearMin,
                             int yearMax,
                             boolean europeanDataAvailable) {

    public record FacetCount(String value, long count) {
    }
}
