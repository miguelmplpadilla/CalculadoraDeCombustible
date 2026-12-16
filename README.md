# ⛽ Calculadora de Combustible

Aplicación web para **buscar el consumo oficial de casi cualquier coche** y **calcular cuánto combustible gastarás en un viaje**. Eliges tu coche, escribes origen y destino, y la app traza la ruta en Google Maps y estima los litros (o kWh) que necesitarás, tramo a tramo, según la velocidad de cada tramo.

![Pantalla principal](docs/screenshots/inicio.png)

---

## Índice

- [Qué hace](#qué-hace)
- [Capturas](#capturas)
- [Cómo está programada](#cómo-está-programada)
  - [Tecnologías](#tecnologías)
  - [Arquitectura](#arquitectura)
  - [Fuentes de datos](#fuentes-de-datos)
  - [Buscador y filtros](#buscador-y-filtros)
  - [Cálculo del consumo en ruta](#cálculo-del-consumo-en-ruta)
  - [Coches añadidos por los usuarios](#coches-añadidos-por-los-usuarios)
  - [Filtro de lenguaje](#filtro-de-lenguaje)
  - [API REST](#api-rest)
- [Puesta en marcha](#puesta-en-marcha)
- [Configuración](#configuración)
- [Tests](#tests)

---

## Qué hace

- **Buscador de vehículos**: más de 70.000 versiones de coches de EE.UU. y Europa. Puedes buscar por marca, modelo, año o palabras sueltas ("híbrido", "tesla", "corolla 2018"), sin preocuparte por las tildes ni las mayúsculas.
- **Filtros**: mercado, marca, año, consumo máximo, combustible, tecnología (convencional, híbrido, enchufable, eléctrico), carrocería, tracción y transmisión. Cada opción indica cuántos resultados tendrías si la marcas, igual que en una tienda online.
- **Ordenación**: por relevancia, más vendidos en España, marca, año o consumo.
- **Ficha del vehículo**: motor, potencia (kW y CV), transmisión, tracción, combustible, emisiones de CO₂ y consumo en ciudad, carretera y combinado (en L/100 km y MPG, o en kWh/100 km y autonomía si es eléctrico).
- **Planificador de ruta**: con Google Maps calcula la ruta entre dos puntos y estima el consumo total y medio, con una tabla de consumo por tramo.
- **Añadir coches**: si tu coche no aparece, puedes añadirlo tú y quedará disponible para todos los usuarios (los datos se guardan en Firestore).
- **URLs que se pueden compartir**: la búsqueda y los filtros se guardan en la URL, así que puedes enviar un enlace con la búsqueda ya hecha.

## Capturas

### Buscador con filtros

Búsqueda de "toyota corolla" filtrando por mercado europeo y tecnología híbrida, ordenada por año:

![Buscador con filtros](docs/screenshots/buscador.png)

### Ficha del vehículo

Al pulsar un resultado se muestran todos sus datos. Si vienen de la guía WLTP del Reino Unido, la app explica cómo se han calculado ciudad y carretera:

![Ficha del vehículo](docs/screenshots/detalle.png)

### Planificador de ruta

Ruta Madrid – Valencia con el coche elegido: distancia, tiempo, velocidad media, combustible estimado y detalle por tramo:

![Planificador de ruta](docs/screenshots/ruta.png)

### Añadir un coche que no está en el catálogo

![Formulario para añadir coche](docs/screenshots/anadir-coche.png)

---

## Cómo está programada

### Tecnologías

| Capa | Tecnología |
|------|------------|
| Backend | Java 17, Spring Boot 3.2 (Spring Web) |
| Vistas | Thymeleaf (una sola página, `index.html`) |
| Frontend | HTML, CSS y JavaScript sin frameworks |
| Mapas y rutas | Google Maps JavaScript API (librería `routes`) |
| Base de datos | Google Firestore (`firebase-admin`), solo para los coches que añaden los usuarios |
| Build | Maven (con *wrapper* `mvnw`) |
| Tests | JUnit 5 + Spring Boot Test |

### Arquitectura

```
src/main/java/com/fuelcalculator
├── FuelCalculatorApplication.java     Punto de entrada de Spring Boot
├── controller/
│   └── VehicleController.java         Página principal y API REST
├── model/
│   ├── VehicleData.java               Datos de un vehículo (común a todas las fuentes)
│   ├── SearchCriteria.java            Texto, filtros, orden y paginación de una búsqueda
│   ├── SearchResponse.java            Resultados + recuento de cada filtro
│   └── UserVehicleRequest.java        Formulario "añadir coche"
├── service/
│   ├── VehicleCatalogService.java     Catálogo en memoria: carga, búsqueda, filtros y orden
│   ├── VehicleCsvParser.java          Lee el CSV de la EPA (EE.UU.)
│   ├── UkCatalogClient.java           Descarga y lee la guía de consumo del Reino Unido (VCA)
│   ├── EuropeanCatalogClient.java     Consulta los datos de matriculaciones de la EEA
│   └── VehicleCategories.java         Traduce combustibles, carrocerías, tracción... al español
├── userdata/
│   ├── FirebaseConfig.java            Conexión con Firestore (opcional)
│   ├── UserVehicleRepository.java     Interfaz de almacenamiento
│   ├── FirestoreUserVehicleRepository.java
│   └── UserVehicleService.java        Validación, límites y alta de coches de usuarios
└── moderation/
    └── ContentFilter.java             Filtro de palabras malsonantes

src/main/resources
├── application.properties             Configuración (fuentes de datos, Firestore, Google Maps)
├── moderation/blocked-words.txt       Lista de palabras bloqueadas
├── templates/index.html               La página
└── static/
    ├── css/styles.css
    └── js/
        ├── app.js                     Buscador, filtros, ficha y formulario
        └── maps.js                    Mapa, ruta y cálculo del consumo
```

El navegador carga una sola página. `app.js` llama a la API REST del backend para buscar y mostrar coches, y `maps.js` habla directamente con Google Maps para la ruta. El backend no guarda estado entre peticiones: todo el catálogo vive en memoria.

### Fuentes de datos

El catálogo se forma con tres fuentes oficiales y públicas, que `VehicleCatalogService` une en una sola lista:

| Fuente | Qué aporta | Cliente |
|--------|-----------|---------|
| [fueleconomy.gov](https://www.fueleconomy.gov) (EPA, EE.UU.) | ~50.000 versiones desde 1984 con consumo ciudad/carretera/combinado | `VehicleCsvParser` |
| [Vehicle Certification Agency](https://carfueldata.vehicle-certification-agency.gov.uk) (Reino Unido) | Coches del mercado europeo con consumo WLTP por fases (2021–2025) | `UkCatalogClient` |
| [Agencia Europea de Medio Ambiente](https://discodata.eea.europa.eu) (EEA) | Coches matriculados en Europa y cuántos se matricularon en España | `EuropeanCatalogClient` |

Cómo funciona la carga:

- **En segundo plano**: al arrancar, un hilo aparte descarga los datos, así que el servidor responde enseguida. Mientras se carga, la API devuelve `503` con `"status": "loading"` y la web vuelve a intentarlo sola.
- **Caché en disco**: los ficheros se guardan en `~/.calculadora-combustible` y solo se vuelven a descargar cuando pasan 30 días.
- **Si una fuente falla, las demás siguen funcionando**. Si la EEA no responde, se usan EE.UU. y Reino Unido y se reintenta cada 10 minutos. La web muestra un aviso mientras tanto.
- **Unificación**: todos los datos se pasan a un mismo `VehicleData`. Se normalizan las marcas (`VW` → `Volkswagen`, `Vauxhall` → `Opel`...) y, si un modelo aparece en la EEA y en la VCA, se usa el de la EEA. Cada fuente tiene su propio rango de identificadores (EPA < 10M, EEA desde 10M, VCA desde 20M, usuarios desde 30M) para que no se repitan.
- **Conversión de unidades**: internamente se trabaja en MPG (como la EPA) y la web lo muestra también en L/100 km. Para eléctricos se usan MPGe y kWh/100 km. La guía WLTP del Reino Unido da el consumo por fases: *ciudad* es la media de las fases baja y media, y *carretera* la de las fases alta y extra alta.

### Buscador y filtros

`VehicleCatalogService.search()` trabaja con el catálogo en memoria:

1. **Texto libre**: se divide en palabras y cada coche debe contenerlas todas. Antes se quitan las tildes y se pasa a minúsculas (`"hibrido"` encuentra `"Híbrido"`). El año también forma parte del texto de búsqueda, así que `"corolla 2018"` funciona.
2. **Relevancia**: suman más puntos las coincidencias exactas de marca y las palabras con las que empieza el modelo. Los coches europeos aparecen antes que los de EE.UU.
3. **Filtros de selección múltiple** (`FACETS`: mercado, marca, combustible, tecnología, carrocería, tracción y transmisión): dentro de un mismo filtro se combinan con *O* y entre filtros distintos con *Y*.
4. **Recuentos**: el número junto a cada opción se calcula aplicando todos los filtros activos **menos el suyo**. Así siempre sabes cuántos resultados tendrías al marcarla.
5. **Orden y paginación**: relevancia, más vendidos en España (según la EEA), marca, año o consumo. Se devuelven 20 resultados por página, como mucho 100.

Para que las búsquedas sean rápidas, cada coche guarda su texto de búsqueda ya normalizado y sus valores de filtro (`record Entry`).

En el navegador, `app.js` espera 300 ms después de cada tecla antes de buscar. Además, cada petición lleva un número para descartar las respuestas que lleguen tarde, y el estado de la búsqueda se guarda en la URL (`history.replaceState`).

### Cálculo del consumo en ruta

`maps.js` pide la ruta a Google Maps (`Route.computeRoutes`) y la recorre paso a paso:

1. Calcula la velocidad media de cada tramo: `distancia / duración`.
2. Elige el consumo según esa velocidad:
   - **≤ 50 km/h** → consumo en ciudad
   - **≥ 90 km/h** → consumo en carretera
   - **entre 50 y 90 km/h** → mezcla proporcional de los dos (interpolación lineal)
3. Consumo del tramo = `km / 100 × consumo por 100 km`.
4. Suma todos los tramos para obtener el total y la media del viaje.

Así, una ruta con mucha autovía se acerca al consumo en carretera y una por ciudad al consumo urbano. En los eléctricos el resultado se da en kWh.

### Coches añadidos por los usuarios

`UserVehicleService` revisa cada coche antes de guardarlo en Firestore:

- **Validación por campo**: longitud, caracteres permitidos, año entre 1950 y el año que viene, y consumo dentro de valores razonables según el combustible (por ejemplo, 8–45 kWh/100 km en eléctricos). Los errores se devuelven por campo (`400`) y el formulario los muestra debajo de cada casilla.
- **Marcas**: si escribes una marca que ya existe, se guarda con el mismo nombre que en el catálogo (`"seat"` → `"SEAT"`).
- **Duplicados**: si el coche ya existe se devuelve `409` con el coche que ya estaba.
- **Límites para evitar abusos**: 5 coches por IP y hora, y 100 en total por hora (`429`).
- Los coches guardados aparecen en el buscador al momento, con el mercado *"Aportado por usuarios"*, y se vuelven a cargar desde Firestore cada vez que arranca la app.

Firestore es **opcional**. Con `firebase.enabled=false` todo lo demás funciona igual y el formulario avisa de que no está disponible.

### Filtro de lenguaje

`ContentFilter` comprueba los textos que escriben los usuarios usando `moderation/blocked-words.txt`. Además detecta los trucos habituales para saltarse un filtro:

- mayúsculas, tildes y letras repetidas (`mieeerda`)
- números y símbolos en lugar de letras (`p0ll4`, `$h1t`)
- letras separadas o tapadas (`p.u.t.a`, `m**rda`)
- cambios de letras que suenan igual (`kabron`)
- palabras al revés y palabras pegadas
- letras de otros alfabetos que parecen latinas, letras "de adorno" (𝓹𝓾𝓽𝓪) y caracteres invisibles
- enlaces y correos

Revisa cada campo por separado y también todos juntos, para que no se pueda partir una palabra entre la marca y el modelo. Para no bloquear coches reales (Mitsubishi **Pajero**, Mazda **Laputa**...), se permiten las palabras que aparecen en el catálogo oficial.

### API REST

| Método | Ruta | Descripción |
|--------|------|-------------|
| `GET` | `/` | Página principal |
| `GET` | `/api/vehicles/search` | Búsqueda. Parámetros: `q`, `yearFrom`, `yearTo`, `maxConsumption`, `sort`, `page`, `size` y los filtros `market`, `make`, `fuel`, `tech`, `body`, `drive`, `trans` (se pueden repetir) |
| `GET` | `/api/vehicles/{id}` | Datos de un vehículo |
| `GET` | `/api/vehicles/custom/status` | Indica si se pueden añadir coches |
| `POST` | `/api/vehicles/custom` | Añade un coche (`201`, `400`, `409`, `429`, `503`) |

Ejemplo:

```
GET /api/vehicles/search?q=corolla&yearFrom=2015&tech=Híbrido&make=Toyota&make=Lexus&sort=consumption_asc
```

La respuesta incluye `total`, `page`, `totalPages`, `results` y `facets`, con el recuento de cada opción de cada filtro.

---

## Puesta en marcha

**Requisitos:** Java 17 o superior y conexión a internet (la primera vez se descargan los catálogos).

```bash
git clone <url-del-repositorio>
cd CalculadoraDeCombustible
./mvnw spring-boot:run
```

Abre <http://localhost:8080>. La primera carga tarda un poco más porque descarga los datos. Las siguientes usan la copia guardada en `~/.calculadora-combustible`.

Para usar otro puerto:

```bash
./mvnw spring-boot:run -Dspring-boot.run.arguments=--server.port=8090
```

## Configuración

Todo se configura en `src/main/resources/application.properties`. También puedes pasar cada opción como argumento o como variable de entorno.

| Propiedad | Para qué sirve |
|-----------|----------------|
| `google.maps.api-key` | Clave de Google Maps (activa **Maps JavaScript API** y **Routes API**) |
| `vehicles.data.max-age-days` | Cada cuántos días se vuelve a descargar el catálogo de la EPA |
| `uk.data.enabled` / `uk.data.urls` | Activa la guía del Reino Unido y elige los años que se descargan |
| `eu.data.enabled` / `eu.data.tables` | Activa los datos de la EEA y elige las tablas que se consultan |
| `eu.data.min-registrations` | Mínimo de matriculaciones para incluir una versión europea |
| `firebase.enabled` | Activa el alta de coches por los usuarios |
| `firebase.project-id` / `firebase.credentials-path` | Proyecto de Firestore y ruta al JSON de la cuenta de servicio |
| `user-vehicles.max-per-client-per-hour` / `max-global-per-hour` | Límites de altas |

> **Importante:** el JSON de la cuenta de servicio de Firebase debe quedarse **fuera del repositorio** (por defecto se busca en `~/.calculadora-combustible/`). Por eso el `.gitignore` ya excluye `*service-account*.json`. También se pueden usar las credenciales por defecto de Google (`GOOGLE_APPLICATION_CREDENTIALS`) o el emulador local de Firestore (`FIRESTORE_EMULATOR_HOST`).

## Tests

```bash
./mvnw test
```

Los tests usan catálogos pequeños de prueba (`TestCatalogs`) en lugar de descargar los reales. Cubren:

- la lectura de los datos de la VCA y de la EEA
- la búsqueda, los filtros y sus recuentos
- el alta de coches de usuarios (validación, duplicados y límites)
- el filtro de lenguaje
- que la aplicación arranca correctamente
