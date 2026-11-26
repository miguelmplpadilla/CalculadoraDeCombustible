package com.fuelcalculator.model;

import com.fasterxml.jackson.dataformat.xml.annotation.JacksonXmlProperty;
import com.fasterxml.jackson.dataformat.xml.annotation.JacksonXmlRootElement;

@JacksonXmlRootElement(localName = "vehicle")
public class VehicleData {

    @JacksonXmlProperty(localName = "id")
    private int id;

    @JacksonXmlProperty(localName = "year")
    private int year;

    @JacksonXmlProperty(localName = "make")
    private String make;

    @JacksonXmlProperty(localName = "model")
    private String model;

    @JacksonXmlProperty(localName = "trany")
    private String transmission;

    @JacksonXmlProperty(localName = "drive")
    private String drive;

    @JacksonXmlProperty(localName = "displ")
    private String displacement;

    @JacksonXmlProperty(localName = "cylinders")
    private String cylinders;

    @JacksonXmlProperty(localName = "fuelType")
    private String fuelType;

    @JacksonXmlProperty(localName = "fuelType1")
    private String fuelType1;

    @JacksonXmlProperty(localName = "city08")
    private double cityMpg;

    @JacksonXmlProperty(localName = "highway08")
    private double highwayMpg;

    @JacksonXmlProperty(localName = "comb08")
    private double combinedMpg;

    @JacksonXmlProperty(localName = "co2TailpipeGpm")
    private double co2Emissions;

    @JacksonXmlProperty(localName = "youSaveSpend")
    private String youSaveSpend;

    @JacksonXmlProperty(localName = "VClass")
    private String vehicleClass;

    // Consumo en L/100km
    public double getCityLper100km() {
        return cityMpg > 0 ? 235.215 / cityMpg : 0;
    }

    public double getHighwayLper100km() {
        return highwayMpg > 0 ? 235.215 / highwayMpg : 0;
    }

    public double getCombinedLper100km() {
        return combinedMpg > 0 ? 235.215 / combinedMpg : 0;
    }

    public int getId() { return id; }
    public void setId(int id) { this.id = id; }
    public int getYear() { return year; }
    public void setYear(int year) { this.year = year; }
    public String getMake() { return make; }
    public void setMake(String make) { this.make = make; }
    public String getModel() { return model; }
    public void setModel(String model) { this.model = model; }
    public String getTransmission() { return transmission; }
    public void setTransmission(String transmission) { this.transmission = transmission; }
    public String getDrive() { return drive; }
    public void setDrive(String drive) { this.drive = drive; }
    public String getDisplacement() { return displacement; }
    public void setDisplacement(String displacement) { this.displacement = displacement; }
    public String getCylinders() { return cylinders; }
    public void setCylinders(String cylinders) { this.cylinders = cylinders; }
    public String getFuelType() { return fuelType; }
    public void setFuelType(String fuelType) { this.fuelType = fuelType; }
    public String getFuelType1() { return fuelType1; }
    public void setFuelType1(String fuelType1) { this.fuelType1 = fuelType1; }
    public double getCityMpg() { return cityMpg; }
    public void setCityMpg(double cityMpg) { this.cityMpg = cityMpg; }
    public double getHighwayMpg() { return highwayMpg; }
    public void setHighwayMpg(double highwayMpg) { this.highwayMpg = highwayMpg; }
    public double getCombinedMpg() { return combinedMpg; }
    public void setCombinedMpg(double combinedMpg) { this.combinedMpg = combinedMpg; }
    public double getCo2Emissions() { return co2Emissions; }
    public void setCo2Emissions(double co2Emissions) { this.co2Emissions = co2Emissions; }
    public String getYouSaveSpend() { return youSaveSpend; }
    public void setYouSaveSpend(String youSaveSpend) { this.youSaveSpend = youSaveSpend; }
    public String getVehicleClass() { return vehicleClass; }
    public void setVehicleClass(String vehicleClass) { this.vehicleClass = vehicleClass; }
}
