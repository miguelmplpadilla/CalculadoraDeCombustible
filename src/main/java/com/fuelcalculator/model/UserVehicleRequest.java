package com.fuelcalculator.model;

/**
 * Coche que añade un usuario cuando no encuentra el suyo en el catálogo.
 *
 * @param make         marca
 * @param model        modelo
 * @param version      versión / motorización (opcional)
 * @param year         año
 * @param fuel         gasolina | diesel | hibrido | hibrido_enchufable | electrico | glp
 * @param transmission manual | automatica (opcional)
 * @param combined     consumo combinado (L/100km, o kWh/100km si es eléctrico)
 * @param city         consumo en ciudad (opcional; si falta se usa el combinado)
 * @param highway      consumo en carretera (opcional; si falta se usa el combinado)
 */
public record UserVehicleRequest(String make,
                                 String model,
                                 String version,
                                 Integer year,
                                 String fuel,
                                 String transmission,
                                 Double combined,
                                 Double city,
                                 Double highway) {
}
