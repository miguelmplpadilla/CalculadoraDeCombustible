package com.fuelcalculator.controller;

import com.fuelcalculator.model.MenuItem;
import com.fuelcalculator.model.VehicleData;
import com.fuelcalculator.service.FuelEconomyService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

import java.util.List;

@Controller
public class VehicleController {

    private final FuelEconomyService fuelEconomyService;

    @Value("${google.maps.api-key}")
    private String googleMapsApiKey;

    public VehicleController(FuelEconomyService fuelEconomyService) {
        this.fuelEconomyService = fuelEconomyService;
    }

    @GetMapping("/")
    public String index(Model model) {
        List<MenuItem> years = fuelEconomyService.getYears();
        model.addAttribute("years", years);
        model.addAttribute("googleMapsApiKey", googleMapsApiKey);
        return "index";
    }

    @GetMapping("/api/makes")
    @ResponseBody
    public List<MenuItem> getMakes(@RequestParam String year) {
        return fuelEconomyService.getMakes(year);
    }

    @GetMapping("/api/models")
    @ResponseBody
    public List<MenuItem> getModels(@RequestParam String year, @RequestParam String make) {
        return fuelEconomyService.getModels(year, make);
    }

    @GetMapping("/api/options")
    @ResponseBody
    public List<MenuItem> getOptions(@RequestParam String year,
                                     @RequestParam String make,
                                     @RequestParam String model) {
        return fuelEconomyService.getOptions(year, make, model);
    }

    @GetMapping("/api/vehicle")
    @ResponseBody
    public VehicleData getVehicle(@RequestParam String vehicleId) {
        return fuelEconomyService.getVehicleData(vehicleId);
    }

    @GetMapping("/api/search")
    @ResponseBody
    public List<VehicleData> searchVehicles(@RequestParam String year,
                                            @RequestParam String make,
                                            @RequestParam String model) {
        return fuelEconomyService.searchVehicles(year, make, model);
    }
}
