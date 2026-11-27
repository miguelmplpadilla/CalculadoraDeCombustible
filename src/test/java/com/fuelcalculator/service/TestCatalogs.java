package com.fuelcalculator.service;

import com.fuelcalculator.model.VehicleData;

import java.util.ArrayList;
import java.util.List;

/** Catálogos pequeños para tests de otros paquetes. */
public final class TestCatalogs {

    private TestCatalogs() {
    }

    /** Catálogo con los pares marca/modelo indicados: "Mitsubishi", "Pajero", "SEAT", "Ibiza"... */
    public static VehicleCatalogService withOfficialVehicles(String... makeModelPairs) {
        List<VehicleData> vehicles = new ArrayList<>();
        for (int i = 0; i + 1 < makeModelPairs.length; i += 2) {
            VehicleData v = new VehicleData();
            v.setId(i + 1);
            v.setYear(2020);
            v.setMake(makeModelPairs[i]);
            v.setModel(makeModelPairs[i + 1]);
            v.setCombinedMpg(40);
            VehicleCategories.apply(v);
            vehicles.add(v);
        }
        VehicleCatalogService catalog = new VehicleCatalogService("http://x", "/tmp", 1, null, null, 30);
        catalog.setVehicles(vehicles);
        return catalog;
    }
}
