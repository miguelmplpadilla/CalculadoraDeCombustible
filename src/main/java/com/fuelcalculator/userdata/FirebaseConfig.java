package com.fuelcalculator.userdata;

import com.google.auth.oauth2.AccessToken;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.cloud.firestore.Firestore;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.cloud.FirestoreClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Conexión con Firestore. Solo se activa con {@code firebase.enabled=true}.
 * <p>
 * Credenciales, por orden:
 * <ol>
 *   <li>{@code firebase.credentials-path}: ruta al JSON de la cuenta de servicio (fuera del repositorio).</li>
 *   <li>Variable de entorno {@code GOOGLE_APPLICATION_CREDENTIALS} u otras credenciales por defecto de Google.</li>
 * </ol>
 * Si existe {@code FIRESTORE_EMULATOR_HOST}, el SDK usa el emulador local en lugar de Firestore real.
 */
@Configuration
@ConditionalOnProperty(name = "firebase.enabled", havingValue = "true")
public class FirebaseConfig {

    private static final Logger log = LoggerFactory.getLogger(FirebaseConfig.class);
    private static final String APP_NAME = "calculadora-combustible";

    @Bean
    public Firestore firestore(@Value("${firebase.project-id}") String projectId,
                               @Value("${firebase.credentials-path:}") String credentialsPath,
                               @Value("${firebase.database-id:(default)}") String databaseId) throws IOException {
        if (projectId == null || projectId.isBlank()) {
            throw new IllegalStateException("Falta firebase.project-id");
        }
        FirebaseOptions options = FirebaseOptions.builder()
                .setProjectId(projectId)
                .setCredentials(credentials(credentialsPath))
                .build();
        FirebaseApp app = FirebaseApp.getApps().stream()
                .filter(a -> a.getName().equals(APP_NAME))
                .findFirst()
                .orElseGet(() -> FirebaseApp.initializeApp(options, APP_NAME));
        log.info("Firestore conectado (proyecto {}, base de datos {})", projectId, databaseId);
        return FirestoreClient.getFirestore(app, databaseId);
    }

    @Bean
    public UserVehicleRepository userVehicleRepository(Firestore firestore,
                                                       @Value("${firebase.collection:vehiculos_usuarios}") String collection) {
        return new FirestoreUserVehicleRepository(firestore, collection);
    }

    private static GoogleCredentials credentials(String path) throws IOException {
        if (System.getenv("FIRESTORE_EMULATOR_HOST") != null) {
            return GoogleCredentials.create(new AccessToken("emulator", null));   // el emulador no comprueba credenciales
        }
        if (path != null && !path.isBlank()) {
            Path file = Path.of(path.replaceFirst("^~", System.getProperty("user.home")));
            try (InputStream in = Files.newInputStream(file)) {
                return GoogleCredentials.fromStream(in);
            }
        }
        return GoogleCredentials.getApplicationDefault();
    }
}
