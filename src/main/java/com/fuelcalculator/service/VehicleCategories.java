package com.fuelcalculator.service;

import com.fuelcalculator.model.VehicleData;

import java.util.Map;

/**
 * Traduce los valores del catálogo de la EPA a categorías en español, más sencillas de filtrar
 * (p. ej. las 35 variantes de "VClass" se agrupan en una decena de tipos de carrocería).
 */
public final class VehicleCategories {

    public static final String UNKNOWN = "Desconocido";

    static final String MARKET_SPAIN = "España";
    static final String MARKET_EUROPE = "Europa";
    static final String MARKET_USA = "EE.UU.";
    public static final String MARKET_USER = "Aportado por usuarios";

    /** Combustibles de la EEA (campo Ft, en minúsculas). */
    private static final Map<String, String> EU_FUEL = Map.ofEntries(
            Map.entry("petrol", "Gasolina"),
            Map.entry("petrol/electric", "Gasolina"),
            Map.entry("diesel", "Diésel"),
            Map.entry("diesel/electric", "Diésel"),
            Map.entry("electric", "Electricidad"),
            Map.entry("lpg", "GLP"),
            Map.entry("ng", "Gas natural"),
            Map.entry("ng-biomethane", "Gas natural"),
            Map.entry("e85", "E85"),
            Map.entry("hydrogen", "Hidrógeno"));

    private static final Map<String, String> FUEL = Map.of(
            "Regular Gasoline", "Gasolina normal",
            "Premium Gasoline", "Gasolina premium",
            "Midgrade Gasoline", "Gasolina intermedia",
            "Diesel", "Diésel",
            "Electricity", "Electricidad",
            "Natural Gas", "Gas natural",
            "Hydrogen", "Hidrógeno");

    private static final Map<String, String> TECHNOLOGY = Map.ofEntries(
            Map.entry("Hybrid", "Híbrido"),
            Map.entry("Plug-in Hybrid", "Híbrido enchufable"),
            Map.entry("EV", "Eléctrico"),
            Map.entry("FFV", "Flex-fuel (E85)"),
            Map.entry("CNG", "Gas natural (GNC)"),
            Map.entry("Bifuel (CNG)", "Bifuel (GNC)"),
            Map.entry("Bifuel (LPG)", "Bifuel (GLP)"),
            Map.entry("FCV", "Pila de hidrógeno"),
            Map.entry("eFCV", "Pila de hidrógeno"),
            // La EPA marca algunos diésel como "Diesel"; el combustible ya se filtra aparte
            Map.entry("Diesel", "Convencional"));

    private VehicleCategories() {
    }

    /** Categorías de un vehículo de la EPA (EE.UU.). */
    static void apply(VehicleData v) {
        v.setMarket(MARKET_USA);
        v.setFuelLabel(v.getFuelType1() == null ? UNKNOWN : FUEL.getOrDefault(v.getFuelType1(), v.getFuelType1()));
        v.setTechnology(v.getAtvType() == null ? "Convencional" : TECHNOLOGY.getOrDefault(v.getAtvType(), v.getAtvType()));
        v.setBodyType(bodyType(v.getVehicleClass()));
        v.setDriveLabel(drive(v.getDrive()));
        v.setTransmissionType(transmission(v.getTransmission()));
    }

    /**
     * Categorías de un vehículo de la EEA. La EEA no publica carrocería, tracción ni caja de cambios.
     *
     * @param fuel campo Ft en minúsculas (petrol, diesel, electric, petrol/electric...)
     * @param mode campo Fm: M mono-combustible, H híbrido, P híbrido enchufable, B bifuel, F flex-fuel, E eléctrico
     */
    static void applyEuropean(VehicleData v, String fuel, String mode) {
        v.setMarket(v.getRegistrationsSpain() > 0 ? MARKET_SPAIN : MARKET_EUROPE);
        v.setFuelLabel(EU_FUEL.getOrDefault(fuel, fuel.isEmpty() ? UNKNOWN : fuel));
        String technology;
        if (fuel.equals("electric") || mode.equals("E")) technology = "Eléctrico";
        else if (fuel.equals("hydrogen")) technology = "Pila de hidrógeno";
        else if (mode.equals("P")) technology = "Híbrido enchufable";
        else if (mode.equals("H") || fuel.endsWith("/electric")) technology = "Híbrido";
        else if (mode.equals("B")) technology = "Bifuel";
        else if (mode.equals("F")) technology = "Flex-fuel (E85)";
        else technology = "Convencional";
        v.setTechnology(technology);
        v.setBodyType(UNKNOWN);
        v.setDriveLabel(UNKNOWN);
        v.setTransmissionType(UNKNOWN);
    }

    /**
     * Categorías de un vehículo de la guía del Reino Unido (VCA). Son coches del mercado europeo,
     * pero la fuente no dice si se venden en España.
     */
    static void applyUk(VehicleData v, String fuel, String powertrain) {
        v.setMarket(MARKET_EUROPE);
        String f = fuel == null ? "" : fuel.toLowerCase();
        String p = powertrain == null ? "" : powertrain.toUpperCase();
        if (p.contains("BEV") || f.equals("electricity")) {
            v.setFuelLabel("Electricidad");
            v.setTechnology("Eléctrico");
        } else {
            v.setFuelLabel(f.contains("diesel") ? "Diésel" : f.contains("lpg") ? "GLP" : f.contains("petrol") ? "Gasolina" : UNKNOWN);
            if (p.contains("PHEV")) v.setTechnology("Híbrido enchufable");
            else if (p.contains("HEV") || f.contains("electric")) v.setTechnology("Híbrido");
            else if (f.contains("lpg")) v.setTechnology("Bifuel (GLP)");
            else v.setTechnology("Convencional");
        }
        v.setBodyType(UNKNOWN);
        v.setDriveLabel(UNKNOWN);
        v.setTransmissionType(ukTransmission(v.getTransmission(), v.getTechnology()));
    }

    /** Códigos de la VCA: M5, 6M, MT = manual; A7, 8A, AT, CVT, DCT, AM... = automática. */
    static String ukTransmission(String code, String technology) {
        if (code == null) {
            return "Eléctrico".equals(technology) ? "Automática" : UNKNOWN;
        }
        String c = code.toUpperCase().replaceAll("[^A-Z]", "");
        if (c.equals("M") || c.equals("MT") || c.startsWith("MAN")) return "Manual";
        if (c.isEmpty()) return UNKNOWN;
        return "Automática";
    }

    static String bodyType(String vClass) {
        if (vClass == null) {
            return UNKNOWN;
        }
        String c = vClass.toLowerCase();
        // El orden importa: "minivan" contiene "van" y "subcompact" contiene "compact"
        if (c.contains("pickup")) return "Pickup";
        if (c.contains("sport utility")) return "SUV";
        if (c.contains("minivan")) return "Monovolumen";
        if (c.contains("van")) return "Furgoneta";
        if (c.contains("station wagon")) return "Familiar";
        if (c.contains("two seater")) return "Biplaza";
        if (c.contains("special purpose")) return "Uso especial";
        if (c.contains("minicompact") || c.contains("subcompact")) return "Pequeño";
        if (c.contains("compact")) return "Compacto";
        if (c.contains("midsize")) return "Mediano";
        if (c.contains("large")) return "Grande";
        return vClass;
    }

    static String drive(String drive) {
        if (drive == null) {
            return UNKNOWN;
        }
        String d = drive.toLowerCase();
        if (d.startsWith("front")) return "Delantera";
        if (d.startsWith("rear")) return "Trasera";
        if (d.contains("4-wheel") || d.contains("all-wheel")) return "Total (4x4 / AWD)";
        if (d.startsWith("2-wheel")) return "2 ruedas (sin especificar)";
        return drive;
    }

    static String transmission(String trany) {
        if (trany == null) {
            return UNKNOWN;
        }
        if (trany.startsWith("Manual")) return "Manual";
        if (trany.startsWith("Auto")) return "Automática";
        return UNKNOWN;
    }
}
