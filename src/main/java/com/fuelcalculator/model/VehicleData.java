package com.fuelcalculator.model;

/**
 * Un vehículo del catálogo. Viene de una de dos fuentes:
 * <ul>
 *   <li>{@code EPA}: fueleconomy.gov (coches vendidos en EE.UU.), con consumo en ciudad/carretera.</li>
 *   <li>{@code EEA}: Agencia Europea de Medio Ambiente (coches matriculados en Europa), con consumo combinado WLTP.</li>
 *   <li>{@code VCA}: guía oficial de consumo del Reino Unido (coches del mercado europeo), con consumo WLTP por fases.</li>
 * </ul>
 * Los consumos se guardan siempre en MPG (o MPGe) para que ambas fuentes se traten igual;
 * los campos en español (bodyType, fuelLabel, market...) son categorías derivadas para los filtros.
 */
public class VehicleData {

    private int id;
    /** EPA, EEA, VCA o USER (añadido por un usuario). */
    private String source = "EPA";
    /** Identificador en el almacén de origen (documento de Firestore para los coches de usuarios). */
    private String externalId;
    private int year;
    private String make;
    private String model;
    private String baseModel;
    /** Acabado / motorización tal como lo publica la fuente (solo VCA), p. ej. "1.2 Turbo 130PS GS". */
    private String version;
    /** Marca con la que se vende en la fuente si es distinta (Opel = "Vauxhall" en Reino Unido). */
    private String originalMake;
    private String transmission;
    private String drive;
    private String displacement;
    private String cylinders;
    private String fuelType;
    private String fuelType1;
    private String atvType;
    private double cityMpg;
    private double highwayMpg;
    private double combinedMpg;
    private double co2Emissions;
    private String youSaveSpend;
    private String vehicleClass;
    /** Autonomía eléctrica en millas (solo eléctricos). */
    private int evRangeMiles;
    /** Consumo eléctrico en Wh/km (solo datos europeos). */
    private double electricWhPerKm;
    /** Potencia en kW (solo datos europeos). */
    private int powerKw;
    /** Matriculaciones en Europa y en España (solo datos europeos; sirven para ordenar por popularidad). */
    private long registrationsEurope;
    private long registrationsSpain;

    // Categorías derivadas (en español) usadas como filtros
    private String bodyType;
    private String fuelLabel;
    private String technology;
    private String driveLabel;
    private String transmissionType;
    /** España, Europa o EE.UU. */
    private String market;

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

    public double getCo2GramsPerKm() {
        return co2Emissions / 1.60934;
    }

    public int getId() { return id; }
    public String getExternalId() { return externalId; }
    public void setExternalId(String externalId) { this.externalId = externalId; }
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
    public void setId(int id) { this.id = id; }
    public int getYear() { return year; }
    public void setYear(int year) { this.year = year; }
    public String getMake() { return make; }
    public void setMake(String make) { this.make = make; }
    public String getModel() { return model; }
    public void setModel(String model) { this.model = model; }
    public String getBaseModel() { return baseModel; }
    public void setBaseModel(String baseModel) { this.baseModel = baseModel; }
    public String getVersion() { return version; }
    public void setVersion(String version) { this.version = version; }
    public String getOriginalMake() { return originalMake; }
    public void setOriginalMake(String originalMake) { this.originalMake = originalMake; }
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
    public String getAtvType() { return atvType; }
    public void setAtvType(String atvType) { this.atvType = atvType; }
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
    public int getEvRangeMiles() { return evRangeMiles; }
    public void setEvRangeMiles(int evRangeMiles) { this.evRangeMiles = evRangeMiles; }
    public double getElectricWhPerKm() { return electricWhPerKm; }
    public void setElectricWhPerKm(double electricWhPerKm) { this.electricWhPerKm = electricWhPerKm; }
    public int getPowerKw() { return powerKw; }
    public void setPowerKw(int powerKw) { this.powerKw = powerKw; }
    public long getRegistrationsEurope() { return registrationsEurope; }
    public void setRegistrationsEurope(long registrationsEurope) { this.registrationsEurope = registrationsEurope; }
    public long getRegistrationsSpain() { return registrationsSpain; }
    public void setRegistrationsSpain(long registrationsSpain) { this.registrationsSpain = registrationsSpain; }
    public String getMarket() { return market; }
    public void setMarket(String market) { this.market = market; }
    public String getBodyType() { return bodyType; }
    public void setBodyType(String bodyType) { this.bodyType = bodyType; }
    public String getFuelLabel() { return fuelLabel; }
    public void setFuelLabel(String fuelLabel) { this.fuelLabel = fuelLabel; }
    public String getTechnology() { return technology; }
    public void setTechnology(String technology) { this.technology = technology; }
    public String getDriveLabel() { return driveLabel; }
    public void setDriveLabel(String driveLabel) { this.driveLabel = driveLabel; }
    public String getTransmissionType() { return transmissionType; }
    public void setTransmissionType(String transmissionType) { this.transmissionType = transmissionType; }
}
