package com.fuelcalculator.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fuelcalculator.model.SearchCriteria;
import com.fuelcalculator.model.SearchResponse;
import com.fuelcalculator.model.VehicleData;
import com.fuelcalculator.service.EuropeanCatalogClient.Aggregate;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class EuropeanCatalogClientTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void sqlAvoidsConstructsBlockedByTheEeaFirewall() {
        String sql = EuropeanCatalogClient.aggregationSql("co2cars_2024Pv29").toUpperCase();
        assertThat(sql).contains("GROUP BY", "IIF(COUNTRY = 'ES'");
        assertThat(sql).doesNotContain("CASE WHEN", "IS NOT NULL", "HAVING", "ORDER BY", "WHERE");
    }

    @Test
    void normalizesMakesUsingKnownEpaNamesAndAliases() {
        Map<String, String> known = Map.of("MERCEDESBENZ", "Mercedes-Benz", "VOLKSWAGEN", "Volkswagen", "ALFAROMEO", "Alfa Romeo");

        assertThat(EuropeanCatalogClient.canonicalMake("MERCEDES BENZ", known)).isEqualTo("Mercedes-Benz");
        assertThat(EuropeanCatalogClient.canonicalMake("VW", known)).isEqualTo("Volkswagen");
        assertThat(EuropeanCatalogClient.canonicalMake("ALFA ROMEO", known)).isEqualTo("Alfa Romeo");
        assertThat(EuropeanCatalogClient.canonicalMake("OPEL", known)).isEqualTo("Opel");
        assertThat(EuropeanCatalogClient.canonicalMake("SEAT", known)).isEqualTo("SEAT");
        assertThat(EuropeanCatalogClient.canonicalMake("SKODA", known)).isEqualTo("Skoda");
    }

    @Test
    void cleansModelNames() {
        assertThat(EuropeanCatalogClient.cleanModel("OPEL CORSA", "Opel")).isEqualTo("Corsa");
        assertThat(EuropeanCatalogClient.cleanModel("ID.3", "Volkswagen")).isEqualTo("ID.3");
        assertThat(EuropeanCatalogClient.cleanModel("C3  AIRCROSS", "Citroen")).isEqualTo("C3 Aircross");
        assertThat(EuropeanCatalogClient.cleanModel("CORSA-E", "Opel")).isEqualTo("Corsa-E");
    }

    @Test
    void aggregatesRowsWithWeightedAveragesAndConvertsUnits() throws Exception {
        Aggregate.Row a = row("""
                {"yr":2023,"Mk":"OPEL","Cn":"CORSA","Ft":"Petrol","Fm":"M","ec":1199,"ep":74,
                 "fc":5.0,"co2":115,"z":null,"er":null,"regs":300,"regsEs":100}""");
        Aggregate.Row b = row("""
                {"yr":2023,"Mk":"Opel","Cn":"Corsa","Ft":"PETROL","Fm":"M","ec":1199,"ep":74,
                 "fc":6.0,"co2":135,"z":null,"er":null,"regs":100,"regsEs":0}""");

        Aggregate agg = new Aggregate("Opel", "Corsa", a);
        agg.add(a);
        agg.add(b);
        VehicleData v = agg.toVehicle(EuropeanCatalogClient.ID_OFFSET + 1);

        assertThat(v.getSource()).isEqualTo("EEA");
        assertThat(v.getMarket()).isEqualTo("España");
        assertThat(v.getRegistrationsEurope()).isEqualTo(400);
        assertThat(v.getRegistrationsSpain()).isEqualTo(100);
        assertThat(v.getDisplacement()).isEqualTo("1.2");
        assertThat(v.getPowerKw()).isEqualTo(74);
        assertThat(v.getFuelLabel()).isEqualTo("Gasolina");
        assertThat(v.getTechnology()).isEqualTo("Convencional");
        // Media ponderada: (5.0*300 + 6.0*100) / 400 = 5.25 L/100km
        assertThat(v.getCombinedLper100km()).isCloseTo(5.25, within(0.05));
        assertThat(v.getCo2GramsPerKm()).isCloseTo(120, within(0.5));
    }

    @Test
    void electricCarsGetMpgeAndRange() throws Exception {
        Aggregate.Row r = row("""
                {"yr":2024,"Mk":"TESLA","Cn":"MODEL Y","Ft":"electric","Fm":"E","ec":null,"ep":220,
                 "fc":null,"co2":0,"z":160,"er":455,"regs":5000,"regsEs":0}""");
        Aggregate agg = new Aggregate("Tesla", "Model Y", r);
        agg.add(r);
        VehicleData v = agg.toVehicle(EuropeanCatalogClient.ID_OFFSET + 2);

        assertThat(v.getMarket()).isEqualTo("Europa");
        assertThat(v.getTechnology()).isEqualTo("Eléctrico");
        assertThat(v.getFuelType1()).isEqualTo("Electricity");
        assertThat(v.getElectricWhPerKm()).isEqualTo(160);
        // 33.705 kWh/gal / (0.160 kWh/km * 1.60934 km/mi) ≈ 130.9 MPGe
        assertThat(v.getCombinedMpg()).isCloseTo(130.9, within(0.2));
        assertThat(v.getEvRangeMiles()).isEqualTo(283);
    }

    @Test
    void plugInHybridsAreDetectedFromFuelMode() throws Exception {
        Aggregate.Row r = row("""
                {"yr":2023,"Mk":"CUPRA","Cn":"FORMENTOR","Ft":"petrol/electric","Fm":"P","ec":1395,"ep":110,
                 "fc":1.4,"co2":32,"z":150,"er":55,"regs":800,"regsEs":400}""");
        Aggregate agg = new Aggregate("Cupra", "Formentor", r);
        agg.add(r);
        VehicleData v = agg.toVehicle(EuropeanCatalogClient.ID_OFFSET + 3);

        assertThat(v.getTechnology()).isEqualTo("Híbrido enchufable");
        assertThat(v.getFuelLabel()).isEqualTo("Gasolina");
        assertThat(v.getFuelType1()).isEqualTo("Gasoline");
    }

    @Test
    void spanishCarsComeFirstThenEuropeThenUsa() throws Exception {
        List<VehicleData> all = new ArrayList<>(VehicleCsvParser.parse(new BufferedReader(new StringReader("""
                id,year,make,model,trany,drive,fuelType1,city08,highway08,comb08,VClass
                1,2023,Audi,A3,Automatic (S7),Front-Wheel Drive,Premium Gasoline,28,38,32,Compact Cars
                """))));
        all.add(european(2, "Opel", "Corsa", 2023, 500, 0));       // solo resto de Europa
        all.add(european(3, "SEAT", "Ibiza", 2023, 900, 300));     // vendido en España
        all.add(european(4, "Dacia", "Sandero", 2023, 2000, 800)); // el más vendido en España

        VehicleCatalogService service = new VehicleCatalogService("http://x", "/tmp", 1, null, null, 30);
        service.setVehicles(all);

        SearchResponse relevance = service.search(new SearchCriteria(null, null, null, null, Map.of(), null, 0, 20));
        assertThat(relevance.results()).extracting(VehicleData::getModel)
                .containsExactly("Sandero", "Ibiza", "Corsa", "A3");
        assertThat(relevance.europeanDataAvailable()).isTrue();

        SearchResponse popular = service.search(new SearchCriteria(null, null, null, null, Map.of(), "popular_es", 0, 20));
        assertThat(popular.results()).extracting(VehicleData::getModel)
                .containsExactly("Sandero", "Ibiza", "Corsa", "A3");

        SearchResponse spainOnly = service.search(new SearchCriteria(null, null, null, null,
                Map.of("market", Set.of("España")), null, 0, 20));
        assertThat(spainOnly.results()).extracting(VehicleData::getMake).containsExactly("Dacia", "SEAT");

        SearchResponse opel = service.search(new SearchCriteria("opel", null, null, null, Map.of(), null, 0, 20));
        assertThat(opel.results()).extracting(VehicleData::getModel).containsExactly("Corsa");
    }

    private static VehicleData european(int n, String make, String model, int year, long regs, long regsEs) throws Exception {
        Aggregate.Row r = row("""
                {"yr":%d,"Mk":"%s","Cn":"%s","Ft":"petrol","Fm":"M","ec":999,"ep":70,
                 "fc":5.5,"co2":125,"regs":%d,"regsEs":%d}""".formatted(year, make, model, regs, regsEs));
        Aggregate agg = new Aggregate(make, model, r);
        agg.add(r);
        return agg.toVehicle(EuropeanCatalogClient.ID_OFFSET + n);
    }

    private static Aggregate.Row row(String json) throws Exception {
        return Aggregate.Row.of(JSON.readTree(json));
    }
}
