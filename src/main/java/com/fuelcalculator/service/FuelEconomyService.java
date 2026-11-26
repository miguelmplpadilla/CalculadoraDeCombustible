package com.fuelcalculator.service;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.dataformat.xml.XmlMapper;
import com.fuelcalculator.model.MenuItem;
import com.fuelcalculator.model.MenuItems;
import com.fuelcalculator.model.VehicleData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@Service
public class FuelEconomyService {

    private static final Logger log = LoggerFactory.getLogger(FuelEconomyService.class);

    private final RestTemplate restTemplate;
    private final XmlMapper xmlMapper;
    private final String baseUrl;

    public FuelEconomyService(RestTemplate restTemplate,
                              @Value("${fueleconomy.api.base-url}") String baseUrl) {
        this.restTemplate = restTemplate;
        this.baseUrl = baseUrl;
        this.xmlMapper = new XmlMapper();
        this.xmlMapper.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    }

    public List<MenuItem> getYears() {
        return fetchMenuItems(baseUrl + "/vehicle/menu/year");
    }

    public List<MenuItem> getMakes(String year) {
        return fetchMenuItems(baseUrl + "/vehicle/menu/make?year=" + year);
    }

    public List<MenuItem> getModels(String year, String make) {
        return fetchMenuItems(baseUrl + "/vehicle/menu/model?year=" + year + "&make=" + make);
    }

    public List<MenuItem> getOptions(String year, String make, String model) {
        return fetchMenuItems(baseUrl + "/vehicle/menu/options?year=" + year
                + "&make=" + make + "&model=" + model);
    }

    public VehicleData getVehicleData(String vehicleId) {
        try {
            String url = baseUrl + "/vehicle/" + vehicleId;
            String xml = restTemplate.getForObject(url, String.class);
            return xmlMapper.readValue(xml, VehicleData.class);
        } catch (Exception e) {
            log.error("Error fetching vehicle data for id {}: {}", vehicleId, e.getMessage());
            return null;
        }
    }

    public List<VehicleData> searchVehicles(String year, String make, String model) {
        List<MenuItem> options = getOptions(year, make, model);
        List<VehicleData> results = new ArrayList<>();
        for (MenuItem option : options) {
            VehicleData vehicle = getVehicleData(option.getValue());
            if (vehicle != null) {
                results.add(vehicle);
            }
        }
        return results;
    }

    private List<MenuItem> fetchMenuItems(String url) {
        try {
            String xml = restTemplate.getForObject(url, String.class);
            MenuItems items = xmlMapper.readValue(xml, MenuItems.class);
            return items.getMenuItem() != null ? items.getMenuItem() : Collections.emptyList();
        } catch (Exception e) {
            log.error("Error fetching menu items from {}: {}", url, e.getMessage());
            return Collections.emptyList();
        }
    }
}
