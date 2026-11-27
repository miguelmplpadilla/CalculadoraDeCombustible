package com.fuelcalculator.moderation;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ContentFilterTest {

    private static ContentFilter filter;

    @BeforeAll
    static void setUp() {
        filter = new ContentFilter();
        // Nombres reales del catálogo que contienen palabras de la lista
        filter.setAllowedWords(List.of("Mitsubishi Pajero", "Mazda Laputa", "Nissan Moco"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            // palabras tal cual, en mayúsculas, con tildes o letras repetidas
            "puta", "PUTA", "Púta", "puuuuta", "mierda", "MIEEERDA", "gilipollas", "cabronazo", "Coño",
            // números y símbolos en lugar de letras
            "p0ll4", "m1erd@", "$h1t", "f4gg0t", "c4br0n", "1d10t4", "pu7a", "8itch", "g1l1p0ll4s",
            // letras separadas
            "p.u.t.a", "p-u-t-a", "p_u_t_a", "p u t a", "pu ta", "m i e r d a", "mier da", "c a b r o n",
            // letras tapadas
            "m**rda", "p*ta", "f#ck", "c*br*n", "sh*t", "g*lipollas",
            // juegos fonéticos
            "kabron", "kabrón", "weon", "fuk", "fvck", "bolludo", "sorra",
            // al revés
            "atup", "adreim", "norbac",
            // pegadas / frases
            "hijo de puta", "hijodeputa", "hijoputa", "Corsa hijo de puta",
            // otros alfabetos y letras de adorno
            "рuta", "ｐｕｔａ", "𝓅𝓊𝓉𝒶", "pu​ta",
            // dentro de un texto más largo
            "Seat Ibiza de mierda", "Opel Corsa PUTA", "Golf GTI fuck",
            // inglés
            "fucking", "motherfucker", "asshole", "bitch", "n1gg3r"
    })
    void blocksProfanityAndObfuscations(String text) {
        assertThat(filter.check(text).allowed()).as(text).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            // coches reales
            "Seat Ibiza", "Opel Corsa", "Volkswagen Golf GTI", "Peugeot 308", "Mitsubishi Pajero", "Mazda Laputa",
            "Nissan Moco", "Toyota C-HR", "Volkswagen ID.3", "Mercedes-Benz A45 AMG", "BMW X5 M50d", "Kia EV6",
            "Ford Ka+", "Volkswagen e-up!", "Cupra Formentor VZ 1.5 e-Hybrid 204 PS", "Dacia Sandero Stepway",
            "Renault Clio E-Tech", "Skoda Octavia Combi 2.0 TDI 150 CV", "Fiat 500", "Citroën C3 Aircross",
            "Toyota Yaris GR", "Seat León FR 1.5 TSI", "Porsche 911 Carrera 4S", "Lancia Ypsilon", "Alfa Romeo Giulia",
            "Ferrari 355 F1", "Audi RS3 Sportback", "Opel Mokka-e", "Hyundai Kona", "Fiat Punto", "Kia Picanto",
            // palabras normales que contienen otras de la lista
            "vehículo", "cálculo", "artículo", "computadora", "disputa", "diputado", "reputación", "ampolla",
            "otro", "particular", "Essex", "sexto", "class", "assistant", "Scunthorpe", "pera", "pollo", "Vergara", "carbon", "nobrac",
            "1.6 HDi 110 CV", "150 HP", "Drv Ass / Pano (04/22)", "Silverado K10 4WD", "Sierra C10 2WD",
            "Roland Garros 150hp", "#1", "2.0 TDI 4Motion DSG", "Versión Sport (2019)"
    })
    void allowsRealCarsAndNormalWords(String text) {
        assertThat(filter.check(text)).as(text).isEqualTo(new ContentFilter.Result(true, null));
    }

    @Test
    void blocksLinksEmailsAndSymbolArt() {
        assertThat(filter.check("visita www.ejemplo.com").reason()).isEqualTo(ContentFilter.REASON_LINKS);
        assertThat(filter.check("https://spam.xyz").reason()).isEqualTo(ContentFilter.REASON_LINKS);
        assertThat(filter.check("escribe a yo@correo.es").reason()).isEqualTo(ContentFilter.REASON_LINKS);
        assertThat(filter.check("8====D").allowed()).isFalse();
        assertThat(filter.check("(.)(.)").allowed()).isFalse();
    }

    @Test
    void blocksTextsThatAreMostlySymbols() {
        assertThat(filter.check("!!!!").reason()).isEqualTo(ContentFilter.REASON_SYMBOLS);
        assertThat(filter.check("%$#@&").reason()).isEqualTo(ContentFilter.REASON_SYMBOLS);
        assertThat(filter.check("aaaaaaa").reason()).isEqualTo(ContentFilter.REASON_SYMBOLS);
        assertThat(filter.check("Corsa ***").reason()).isEqualTo(ContentFilter.REASON_SYMBOLS);
    }

    @Test
    void blocksOtherAlphabets() {
        assertThat(filter.check("Жигули").reason()).isEqualTo(ContentFilter.REASON_ALPHABET);
    }

    @Test
    void customListsUseTheSameRules() {
        ContentFilter custom = new ContentFilter(List.of("# comentario", "=caca", "^tont"));
        assertThat(custom.check("c4c4").allowed()).isFalse();
        assertThat(custom.check("tontísimo").allowed()).isFalse();
        assertThat(custom.check("cacahuete").allowed()).isTrue();
        assertThat(custom.check("puta").allowed()).isTrue();
    }
}
