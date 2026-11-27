package com.fuelcalculator.service;

import com.fuelcalculator.model.SearchCriteria;
import com.fuelcalculator.model.SearchResponse;
import com.fuelcalculator.model.VehicleData;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.StringReader;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class VehicleCatalogServiceTest {

    private static final String CSV = """
            id,year,make,model,baseModel,trany,drive,displ,cylinders,fuelType,fuelType1,atvType,city08,highway08,comb08,co2TailpipeGpm,VClass,range
            1,2018,Toyota,Corolla,Corolla,Automatic (S7),Front-Wheel Drive,1.8,4,Regular,Regular Gasoline,,28,36,31,286,Compact Cars,0
            2,2020,Toyota,Prius,Prius,Automatic (variable gear ratios),Front-Wheel Drive,1.8,4,Regular,Regular Gasoline,Hybrid,54,50,52,170,Midsize Cars,0
            3,2015,Honda,Civic,Civic,Manual 6-spd,Front-Wheel Drive,1.8,4,Regular,Regular Gasoline,,30,39,33,269,Compact Cars,0
            4,2022,Tesla,Model 3,Model 3,Automatic (A1),Rear-Wheel Drive,,,Electricity,Electricity,EV,138,126,132,0,Midsize Cars,272
            5,2010,Ford,F150 Pickup 4WD,F150,Automatic 6-spd,4-Wheel Drive,5.4,8,Regular,Regular Gasoline,,14,18,15,592,"Standard Pickup Trucks, 4WD",0
            """;

    private VehicleCatalogService service;

    @BeforeEach
    void setUp() throws Exception {
        service = new VehicleCatalogService("http://localhost/unused.zip", "/tmp/unused", 30, null, null, 30);
        service.setVehicles(VehicleCsvParser.parse(new BufferedReader(new StringReader(CSV))));
    }

    @Test
    void parsesCsvAndDerivesSpanishCategories() throws Exception {
        List<VehicleData> vehicles = VehicleCsvParser.parse(new BufferedReader(new StringReader(CSV)));

        assertThat(vehicles).hasSize(5);
        VehicleData tesla = vehicles.get(3);
        assertThat(tesla.getFuelLabel()).isEqualTo("Electricidad");
        assertThat(tesla.getTechnology()).isEqualTo("Eléctrico");
        assertThat(tesla.getDriveLabel()).isEqualTo("Trasera");
        assertThat(tesla.getDisplacement()).isNull();
        assertThat(tesla.getEvRangeMiles()).isEqualTo(272);

        VehicleData f150 = vehicles.get(4);
        assertThat(f150.getVehicleClass()).isEqualTo("Standard Pickup Trucks, 4WD");
        assertThat(f150.getBodyType()).isEqualTo("Pickup");
        assertThat(f150.getDriveLabel()).isEqualTo("Total (4x4 / AWD)");
        assertThat(vehicles.get(2).getTransmissionType()).isEqualTo("Manual");
    }

    @Test
    void emptySearchIsOrderedByMakeThenModel() {
        SearchResponse r = service.search(criteria(null, null, null, Map.of(), null));

        assertThat(r.total()).isEqualTo(5);
        assertThat(r.results()).extracting(VehicleData::getMake)
                .containsExactly("Ford", "Honda", "Tesla", "Toyota", "Toyota");
        assertThat(ids(r)).containsExactly(5, 3, 4, 1, 2);
        assertThat(r.yearMin()).isEqualTo(2010);
        assertThat(r.yearMax()).isEqualTo(2022);
    }

    @Test
    void freeTextMatchesAllWordsIgnoringCaseAndAccents() {
        assertThat(ids(service.search(criteria("toyota", null, null, Map.of(), null)))).containsExactlyInAnyOrder(1, 2);
        assertThat(ids(service.search(criteria("TOYOTA 2018", null, null, Map.of(), null)))).containsExactly(1);
        assertThat(ids(service.search(criteria("hibrido", null, null, Map.of(), null)))).containsExactly(2);
        assertThat(ids(service.search(criteria("suv", null, null, Map.of(), null)))).isEmpty();
    }

    @Test
    void yearRangeIsInclusive() {
        SearchResponse r = service.search(criteria(null, 2015, 2020, Map.of(), null));
        assertThat(ids(r)).containsExactlyInAnyOrder(2, 1, 3);
    }

    @Test
    void facetsCombineAndCountIgnoringTheirOwnSelection() {
        SearchResponse r = service.search(criteria(null, null, null, Map.of("make", Set.of("Toyota")), null));

        assertThat(ids(r)).containsExactlyInAnyOrder(1, 2);
        // La marca sigue mostrando todas las opciones para poder añadir otra
        assertThat(r.facets().get("make")).hasSize(4);
        // Los demás filtros solo cuentan los Toyota
        assertThat(r.facets().get("tech"))
                .extracting(SearchResponse.FacetCount::value, SearchResponse.FacetCount::count)
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple("Convencional", 1L),
                        org.assertj.core.groups.Tuple.tuple("Híbrido", 1L));

        SearchResponse both = service.search(criteria(null, null, null,
                Map.of("make", Set.of("Toyota", "Honda"), "trans", Set.of("Manual")), null));
        assertThat(ids(both)).containsExactly(3);
    }

    @Test
    void sortsByLowestConsumptionAndFiltersByMaxConsumption() {
        SearchResponse r = service.search(criteria(null, null, null, Map.of(), "consumption_asc"));
        assertThat(ids(r)).containsExactly(4, 2, 3, 1, 5);

        SearchResponse max8 = service.search(new SearchCriteria(null, null, null, 8.0, Map.of(), null, 0, 20));
        assertThat(ids(max8)).containsExactlyInAnyOrder(1, 2, 3, 4);
    }

    @Test
    void paginatesAndClampsOutOfRangePages() {
        SearchResponse page = service.search(new SearchCriteria(null, null, null, null, Map.of(), "year_asc", 1, 2));
        assertThat(page.totalPages()).isEqualTo(3);
        assertThat(ids(page)).containsExactly(1, 2);

        SearchResponse tooFar = service.search(new SearchCriteria(null, null, null, null, Map.of(), "year_asc", 99, 2));
        assertThat(tooFar.page()).isEqualTo(2);
        assertThat(ids(tooFar)).containsExactly(4);
    }

    @Test
    void searchBeforeLoadingThrowsNotReady() {
        VehicleCatalogService notLoaded = new VehicleCatalogService("http://x", "/tmp", 1, null, null, 30);
        assertThatThrownBy(() -> notLoaded.search(criteria(null, null, null, Map.of(), null)))
                .isInstanceOf(VehicleCatalogService.CatalogNotReadyException.class);
    }

    private static SearchCriteria criteria(String q, Integer from, Integer to, Map<String, Set<String>> sel, String sort) {
        return new SearchCriteria(q, from, to, null, sel, sort, 0, 20);
    }

    private static List<Integer> ids(SearchResponse r) {
        return r.results().stream().map(VehicleData::getId).toList();
    }
}
