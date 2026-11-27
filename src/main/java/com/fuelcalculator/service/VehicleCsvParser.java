package com.fuelcalculator.service;

import com.fuelcalculator.model.VehicleData;

import java.io.BufferedReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Lee el CSV de vehículos de fueleconomy.gov (https://www.fueleconomy.gov/feg/ws/index.shtml#vehicle).
 * Las columnas se localizan por nombre, así que el orden del fichero no importa.
 */
final class VehicleCsvParser {

    private VehicleCsvParser() {
    }

    static List<VehicleData> parse(BufferedReader reader) throws IOException {
        String headerLine = reader.readLine();
        if (headerLine == null) {
            return List.of();
        }
        List<String> header = parseLine(headerLine.replace("﻿", ""));
        Map<String, Integer> index = new HashMap<>();
        for (int i = 0; i < header.size(); i++) {
            index.put(header.get(i).trim(), i);
        }

        List<VehicleData> vehicles = new ArrayList<>();
        String line;
        while ((line = reader.readLine()) != null) {
            // Un campo entre comillas puede contener saltos de línea
            StringBuilder record = new StringBuilder(line);
            while (countQuotes(record) % 2 != 0) {
                String next = reader.readLine();
                if (next == null) {
                    break;
                }
                record.append('\n').append(next);
            }
            if (record.toString().isBlank()) {
                continue;
            }
            VehicleData vehicle = toVehicle(new Row(parseLine(record.toString()), index));
            if (vehicle.getId() > 0) {
                vehicles.add(vehicle);
            }
        }
        return vehicles;
    }

    private static VehicleData toVehicle(Row row) {
        VehicleData v = new VehicleData();
        v.setId(row.integer("id"));
        v.setYear(row.integer("year"));
        v.setMake(row.text("make"));
        v.setModel(row.text("model"));
        v.setBaseModel(row.text("baseModel"));
        v.setTransmission(row.text("trany"));
        v.setDrive(row.text("drive"));
        v.setDisplacement(row.text("displ"));
        v.setCylinders(row.text("cylinders"));
        v.setFuelType(row.text("fuelType"));
        v.setFuelType1(row.text("fuelType1"));
        v.setAtvType(row.text("atvType"));
        v.setCityMpg(row.number("city08"));
        v.setHighwayMpg(row.number("highway08"));
        v.setCombinedMpg(row.number("comb08"));
        v.setCo2Emissions(Math.max(0, row.number("co2TailpipeGpm")));
        v.setYouSaveSpend(row.text("youSaveSpend"));
        v.setVehicleClass(row.text("VClass"));
        v.setEvRangeMiles(row.integer("range"));
        VehicleCategories.apply(v);
        return v;
    }

    /** Divide una línea CSV respetando comillas ("" dentro de comillas = comilla literal). */
    static List<String> parseLine(String line) {
        List<String> fields = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < line.length() && line.charAt(i + 1) == '"') {
                        current.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    current.append(c);
                }
            } else if (c == '"') {
                inQuotes = true;
            } else if (c == ',') {
                fields.add(current.toString());
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        fields.add(current.toString());
        return fields;
    }

    private static int countQuotes(CharSequence s) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == '"') {
                n++;
            }
        }
        return n;
    }

    private record Row(List<String> fields, Map<String, Integer> index) {

        String text(String column) {
            Integer i = index.get(column);
            if (i == null || i >= fields.size()) {
                return null;
            }
            String value = fields.get(i).trim();
            return value.isEmpty() ? null : value;
        }

        double number(String column) {
            String value = text(column);
            if (value == null) {
                return 0;
            }
            try {
                return Double.parseDouble(value);
            } catch (NumberFormatException e) {
                return 0;
            }
        }

        int integer(String column) {
            return (int) number(column);
        }
    }
}
