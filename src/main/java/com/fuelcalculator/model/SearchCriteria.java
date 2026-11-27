package com.fuelcalculator.model;

import java.util.Map;
import java.util.Set;

/**
 * Parámetros de una búsqueda en el catálogo.
 *
 * @param query          texto libre (marca, modelo, año...); puede ser null
 * @param yearFrom       año mínimo (incluido); null = sin límite
 * @param yearTo         año máximo (incluido); null = sin límite
 * @param maxConsumption consumo combinado máximo en L/100km; null = sin límite
 * @param selected       valores marcados por cada filtro (clave = make, fuel, tech, body, drive, trans)
 * @param sort           relevance | year_desc | year_asc | consumption_asc | consumption_desc | make_asc
 * @param page           página (empieza en 0)
 * @param size           resultados por página
 */
public record SearchCriteria(String query,
                             Integer yearFrom,
                             Integer yearTo,
                             Double maxConsumption,
                             Map<String, Set<String>> selected,
                             String sort,
                             int page,
                             int size) {
}
