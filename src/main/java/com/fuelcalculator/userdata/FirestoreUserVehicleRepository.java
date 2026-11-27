package com.fuelcalculator.userdata;

import com.fuelcalculator.model.UserVehicleRequest;
import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.FieldValue;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.QueryDocumentSnapshot;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Guarda los coches de los usuarios en una colección de Firestore. Cada documento tiene los campos
 * del formulario más {@code createdAt} (hora del servidor) y {@code status} ("publicado").
 */
public class FirestoreUserVehicleRepository implements UserVehicleRepository {

    static final String STATUS_PUBLISHED = "publicado";
    private static final long TIMEOUT_SECONDS = 15;

    private final CollectionReference collection;

    public FirestoreUserVehicleRepository(Firestore firestore, String collectionName) {
        this.collection = firestore.collection(collectionName);
    }

    @Override
    public List<StoredVehicle> findAll() throws Exception {
        List<StoredVehicle> result = new ArrayList<>();
        for (QueryDocumentSnapshot doc : collection.whereEqualTo("status", STATUS_PUBLISHED)
                .get().get(TIMEOUT_SECONDS, TimeUnit.SECONDS).getDocuments()) {
            result.add(new StoredVehicle(doc.getId(), fromDocument(doc)));
        }
        return result;
    }

    @Override
    public String save(UserVehicleRequest v) throws Exception {
        Map<String, Object> doc = new HashMap<>();
        doc.put("make", v.make());
        doc.put("model", v.model());
        doc.put("version", v.version());
        doc.put("year", v.year());
        doc.put("fuel", v.fuel());
        doc.put("transmission", v.transmission());
        doc.put("combined", v.combined());
        doc.put("city", v.city());
        doc.put("highway", v.highway());
        doc.put("unit", "electrico".equals(v.fuel()) ? "kWh/100km" : "L/100km");
        doc.put("status", STATUS_PUBLISHED);
        doc.put("createdAt", FieldValue.serverTimestamp());
        return collection.add(doc).get(TIMEOUT_SECONDS, TimeUnit.SECONDS).getId();
    }

    private static UserVehicleRequest fromDocument(DocumentSnapshot d) {
        Long year = d.getLong("year");
        return new UserVehicleRequest(
                d.getString("make"),
                d.getString("model"),
                d.getString("version"),
                year == null ? null : year.intValue(),
                d.getString("fuel"),
                d.getString("transmission"),
                d.getDouble("combined"),
                d.getDouble("city"),
                d.getDouble("highway"));
    }
}
