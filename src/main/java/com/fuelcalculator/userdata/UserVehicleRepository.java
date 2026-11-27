package com.fuelcalculator.userdata;

import com.fuelcalculator.model.UserVehicleRequest;

import java.util.List;

/** Dónde se guardan los coches que añaden los usuarios (Firestore en producción). */
public interface UserVehicleRepository {

    /** Coche guardado, con el identificador que le asignó el almacén. */
    record StoredVehicle(String id, UserVehicleRequest data) {
    }

    List<StoredVehicle> findAll() throws Exception;

    /** Guarda un coche ya validado y devuelve su identificador. */
    String save(UserVehicleRequest vehicle) throws Exception;
}
