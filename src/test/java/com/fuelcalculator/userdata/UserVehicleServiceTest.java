package com.fuelcalculator.userdata;

import com.fuelcalculator.model.SearchCriteria;
import com.fuelcalculator.model.UserVehicleRequest;
import com.fuelcalculator.model.VehicleData;
import com.fuelcalculator.moderation.ContentFilter;
import com.fuelcalculator.service.TestCatalogs;
import com.fuelcalculator.service.VehicleCatalogService;
import com.fuelcalculator.userdata.UserVehicleService.DuplicateVehicleException;
import com.fuelcalculator.userdata.UserVehicleService.InvalidVehicleException;
import com.fuelcalculator.userdata.UserVehicleService.NotConfiguredException;
import com.fuelcalculator.userdata.UserVehicleService.TooManyRequestsException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.assertj.core.api.Assertions.within;

class UserVehicleServiceTest {

    /** Firestore de mentira: guarda en una lista. */
    static class InMemoryRepository implements UserVehicleRepository {
        final List<StoredVehicle> saved = new ArrayList<>();

        @Override
        public List<StoredVehicle> findAll() {
            return List.copyOf(saved);
        }

        @Override
        public String save(UserVehicleRequest vehicle) {
            String id = "doc" + (saved.size() + 1);
            saved.add(new StoredVehicle(id, vehicle));
            return id;
        }
    }

    private InMemoryRepository repository;
    private VehicleCatalogService catalog;
    private UserVehicleService service;

    @BeforeEach
    void setUp() {
        repository = new InMemoryRepository();
        catalog = TestCatalogs.withOfficialVehicles("Mitsubishi", "Pajero", "SEAT", "Ibiza");
        Clock clock = Clock.fixed(Instant.parse("2026-11-27T10:00:00Z"), ZoneOffset.UTC);
        service = new UserVehicleService(repository, catalog, new ContentFilter(), clock, 3, 100);
    }

    private static UserVehicleRequest request(String make, String model, String version) {
        return new UserVehicleRequest(make, model, version, 2019, "gasolina", "manual", 6.2, 7.8, 5.1);
    }

    @Test
    void savesValidVehicleAndAddsItToTheSearch() {
        VehicleData v = service.submit(request("seat", "Arona", "1.0 TSI 110 CV FR"), "1.2.3.4");

        assertThat(repository.saved).hasSize(1);
        assertThat(v.getMake()).isEqualTo("SEAT");                 // se usa la marca oficial
        assertThat(v.getSource()).isEqualTo("USER");
        assertThat(v.getExternalId()).isEqualTo("doc1");
        assertThat(v.getMarket()).isEqualTo("Aportado por usuarios");
        assertThat(v.getCombinedLper100km()).isCloseTo(6.2, within(0.05));
        assertThat(v.getCityLper100km()).isCloseTo(7.8, within(0.05));
        assertThat(v.getTransmissionType()).isEqualTo("Manual");

        var found = catalog.search(new SearchCriteria("arona", null, null, null, Map.of(), null, 0, 20));
        assertThat(found.results()).extracting(VehicleData::getModel).containsExactly("Arona");
    }

    @Test
    void rejectsProfanityInAnyFieldAndSplitAcrossFields() {
        assertErrorOn(request("SEAT", "Ibiza de m1erd@", null), "model");
        assertErrorOn(request("P.u.t.a", "Ibiza", null), "make");
        assertErrorOn(request("SEAT", "Ibiza", "versión f*ck"), "version");
        // "hijo de" en la marca y "puta" en el modelo
        assertErrorOn(request("Hijo de", "Pu ta", null), "model");
        assertThat(repository.saved).isEmpty();
    }

    @Test
    void allowsRealCarNamesThatLookLikeBadWords() {
        VehicleData v = service.submit(request("Mitsubishi", "Pajero", "3.2 DI-D"), "1.2.3.4");
        assertThat(v.getModel()).isEqualTo("Pajero");
    }

    @Test
    void validatesFieldsAndRanges() {
        InvalidVehicleException e = catchThrowableOfType(() -> service.submit(
                new UserVehicleRequest("", "x".repeat(41), null, 1900, "petroleo", "semi", 90.0, 0.5, null), "ip"),
                InvalidVehicleException.class);

        assertThat(e.getErrors()).containsKeys("make", "model", "year", "fuel", "transmission", "combined", "city");
        assertThat(repository.saved).isEmpty();
    }

    @Test
    void rejectsLinksAndStrangeCharacters() {
        assertErrorOn(request("SEAT", "www.spam.com", null), "model");
        assertErrorOn(request("SEAT", "Ibiza <script>", null), "model");
        assertErrorOn(request("SEAT", "Ibiza ★", null), "model");
    }

    @Test
    void electricCarsUseKwh() {
        VehicleData v = service.submit(
                new UserVehicleRequest("Cupra", "Born", "58 kWh", 2023, "electrico", null, 16.0, null, null), "ip");
        assertThat(v.getTechnology()).isEqualTo("Eléctrico");
        assertThat(v.getFuelType1()).isEqualTo("Electricity");
        assertThat(v.getElectricWhPerKm()).isEqualTo(160);
        assertThat(v.getTransmissionType()).isEqualTo("Automática");

        assertErrorOn(new UserVehicleRequest("Cupra", "Born", null, 2023, "electrico", null, 3.0, null, null), "combined");
    }

    @Test
    void duplicatesReturnTheExistingVehicle() {
        VehicleData first = service.submit(request("SEAT", "Arona", "1.0 TSI"), "a");
        DuplicateVehicleException dup = catchThrowableOfType(
                () -> service.submit(request("seat", "ARONA", "1.0 tsi"), "b"), DuplicateVehicleException.class);

        assertThat(dup.getExisting()).isSameAs(first);
        assertThat(repository.saved).hasSize(1);
    }

    @Test
    void limitsSubmissionsPerClient() {
        service.submit(request("SEAT", "Arona", "A"), "same-ip");
        service.submit(request("SEAT", "Arona", "B"), "same-ip");
        service.submit(request("SEAT", "Arona", "C"), "same-ip");
        assertThatThrownBy(() -> service.submit(request("SEAT", "Arona", "D"), "same-ip"))
                .isInstanceOf(TooManyRequestsException.class);
        // otra persona sí puede
        service.submit(request("SEAT", "Arona", "D"), "other-ip");
        assertThat(repository.saved).hasSize(4);
    }

    @Test
    void loadsSavedVehiclesIntoTheCatalog() throws Exception {
        repository.save(request("Lada", "Niva", "1.7"));
        service.loadSaved();
        Thread.sleep(300);   // la carga va en segundo plano

        var found = catalog.search(new SearchCriteria("niva", null, null, null, Map.of(), null, 0, 20));
        assertThat(found.results()).extracting(VehicleData::getMake).containsExactly("Lada");
    }

    @Test
    void withoutFirestoreSubmissionsAreRejected() {
        UserVehicleService disabled = new UserVehicleService(null, catalog, new ContentFilter(), Clock.systemUTC(), 5, 100);
        assertThat(disabled.isEnabled()).isFalse();
        assertThatThrownBy(() -> disabled.submit(request("SEAT", "Arona", null), "ip"))
                .isInstanceOf(NotConfiguredException.class);
    }

    private void assertErrorOn(UserVehicleRequest r, String field) {
        InvalidVehicleException e = catchThrowableOfType(() -> service.submit(r, "ip-" + field), InvalidVehicleException.class);
        assertThat(e).as("%s debería fallar en %s", r, field).isNotNull();
        assertThat(e.getErrors()).containsKey(field);
    }
}
