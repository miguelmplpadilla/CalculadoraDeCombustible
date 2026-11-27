package com.fuelcalculator.service;

import com.fuelcalculator.model.VehicleData;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.StringReader;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class UkCatalogClientTest {

    // Columnas reales de la guía 2025 (subconjunto, en otro orden: se leen por nombre)
    private static final String CSV = """
            Manufacturer,Model,Description,Transmission,Engine Capacity,Fuel Type,Powertrain,Engine Power (PS),Engine Power (Kw),Wh/km,Maximum range (Km),WLTP Metric Low,WLTP Metric Medium,WLTP Metric High,WLTP Metric Extra High,WLTP Metric Combined,WLTP Metric Combined (Weighted),WLTP CO2,WLTP CO2 Weighted,Equivalent All Electric Range KM
            VAUXHALL,Corsa,1.2 Turbo  100PS GS,M6,1199,Petrol,Internal Combustion Engine (ICE),100,74,,,6.9,5.2,4.8,6.2,5.6,0.0,127,0,
            DACIA,Bigster,Expression Hybrid 155 MY25,A6,1793,Petrol Electric,Hybrid Electric Vehicle (HEV),155,114,,,4.9,3.5,4.1,5.6,4.6,0.0,105,0,
            SEAT,CUPRA Born,CUPRA Born V1 59 kWh 230PS e-Boost,N/A,0,Electricity,Battery Electric Vehicle (BEV),230,170,156,426,0.0,0.0,0.0,0.0,0.0,0.0,0,0,
            TOYOTA,Prius Plug-in (MY26),2.0 PHEV,CVT,1987,Electricity / Petrol,Plug-in Hybrid Electric Vehicle (PHEV),223,164,,,4.0,3.9,4.2,5.6,4.6,0.5,11,11,86
            VAUXHALL,ASTRA Sports Tourer,1.2 Turbo 130PS GS,M6,1199,Petrol,Internal Combustion Engine (ICE),130,96,,,6.9,5.2,4.8,6.2,5.6,0.0,127,0,
            VAUXHALL,ASTRA Sports Tourer,1.2 Turbo 130PS GS,M6,1199,Petrol,Internal Combustion Engine (ICE),130,96,,,6.9,5.2,4.8,6.2,5.6,0.0,127,0,
            DACIA,All New Sandero,Access SCe 65,M5,999,Petrol,Internal Combustion Engine (ICE),65,48,,,7.1,5.3,4.7,5.9,5.5,0.0,124,0,
            TOYOTA,GR Yaris,1.6 Turbo,M6,1618,Petrol,Internal Combustion Engine (ICE),261,192,,,12.2,7.9,7.1,8.4,8.3,0.0,186,0,
            ,,,,,,,,,,,,,,,,,,,
            """;

    private static List<VehicleData> parse() throws Exception {
        return UkCatalogClient.parse(new BufferedReader(new StringReader(CSV)), 2025, Map.of("TOYOTA", "Toyota"));
    }

    @Test
    void vauxhallIsShownAsOpel() throws Exception {
        VehicleData corsa = parse().get(0);

        assertThat(corsa.getMake()).isEqualTo("Opel");
        assertThat(corsa.getOriginalMake()).isEqualTo("Vauxhall");
        assertThat(corsa.getModel()).isEqualTo("Corsa");
        assertThat(corsa.getVersion()).isEqualTo("1.2 Turbo 100PS GS");
        assertThat(corsa.getSource()).isEqualTo("VCA");
        assertThat(corsa.getMarket()).isEqualTo("Europa");
        assertThat(corsa.getTransmissionType()).isEqualTo("Manual");
        assertThat(corsa.getDisplacement()).isEqualTo("1.2");
        assertThat(corsa.getPowerKw()).isEqualTo(74);
        // Ciudad = media de fases baja y media (6.9+5.2)/2; carretera = alta y extra alta (4.8+6.2)/2
        assertThat(corsa.getCityLper100km()).isCloseTo(6.05, within(0.05));
        assertThat(corsa.getHighwayLper100km()).isCloseTo(5.5, within(0.05));
        assertThat(corsa.getCombinedLper100km()).isCloseTo(5.6, within(0.05));
        assertThat(corsa.getCo2GramsPerKm()).isCloseTo(127, within(0.5));
    }

    @Test
    void hybridsElectricAndCupraAreRecognised() throws Exception {
        List<VehicleData> vehicles = parse();

        VehicleData bigster = vehicles.get(1);
        assertThat(bigster.getTechnology()).isEqualTo("Híbrido");
        assertThat(bigster.getFuelLabel()).isEqualTo("Gasolina");
        assertThat(bigster.getTransmissionType()).isEqualTo("Automática");

        VehicleData born = vehicles.get(2);
        assertThat(born.getMake()).isEqualTo("Cupra");
        assertThat(born.getModel()).isEqualTo("Born");
        assertThat(born.getTechnology()).isEqualTo("Eléctrico");
        assertThat(born.getFuelType1()).isEqualTo("Electricity");
        assertThat(born.getElectricWhPerKm()).isEqualTo(156);
        assertThat(born.getTransmissionType()).isEqualTo("Automática");
        assertThat(born.getEvRangeMiles()).isEqualTo(265);
    }

    @Test
    void plugInHybridsUseWeightedCombinedAndChargeSustainingPhases() throws Exception {
        VehicleData prius = parse().get(3);

        assertThat(prius.getMake()).isEqualTo("Toyota");
        assertThat(prius.getModel()).isEqualTo("Prius Plug-in");
        assertThat(prius.getTechnology()).isEqualTo("Híbrido enchufable");
        assertThat(prius.getCombinedLper100km()).isCloseTo(0.5, within(0.05));
        assertThat(prius.getCityLper100km()).isCloseTo(3.95, within(0.05));
        assertThat(prius.getCo2GramsPerKm()).isCloseTo(11, within(0.5));
        assertThat(prius.getEvRangeMiles()).isEqualTo(53);
    }

    @Test
    void skipsEmptyRowsAndExactDuplicates() throws Exception {
        assertThat(parse()).hasSize(7);
    }

    @Test
    void normalizesModelNames() throws Exception {
        List<VehicleData> vehicles = parse();
        assertThat(vehicles.get(4).getModel()).isEqualTo("Astra Sports Tourer");
        assertThat(vehicles.get(5).getModel()).isEqualTo("Sandero");
        assertThat(vehicles.get(6).getModel()).isEqualTo("GR Yaris");
    }

    @Test
    void europeanAgencyDataReplacesSameModelFromUk() throws Exception {
        List<VehicleData> uk = parse();
        VehicleData eeaCorsa = new VehicleData();
        eeaCorsa.setMake("Opel");
        eeaCorsa.setModel("Corsa");
        eeaCorsa.setYear(2025);

        List<VehicleData> kept = VehicleCatalogService.withoutModelsIn(uk, List.of(eeaCorsa));
        assertThat(kept).extracting(VehicleData::getModel).containsExactly("Bigster", "Born", "Prius Plug-in", "Astra Sports Tourer", "Sandero", "GR Yaris");
    }
}
