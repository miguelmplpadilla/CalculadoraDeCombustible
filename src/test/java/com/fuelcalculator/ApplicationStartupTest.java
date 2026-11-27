package com.fuelcalculator;

import com.fuelcalculator.userdata.UserVehicleService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;

/** Comprueba que la aplicación arranca (sin descargar nada y sin Firestore). */
@SpringBootTest(properties = {
        "vehicles.data.url=http://localhost:1/no-existe.zip",
        "vehicles.data.cache-dir=target/test-cache",
        "eu.data.enabled=false",
        "uk.data.enabled=false",
        "firebase.enabled=false"
})
class ApplicationStartupTest {

    @Autowired
    UserVehicleService userVehicles;

    @Test
    void contextLoadsWithFirestoreDisabled() {
        assertThat(userVehicles.isEnabled()).isFalse();
    }
}
