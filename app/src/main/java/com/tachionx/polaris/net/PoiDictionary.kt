package com.tachionx.polaris.net

import java.text.Normalizer

/**
 * Categorie riconosciute scrivendo nella barra di ricerca ("officine", "panettiere", "gas station", "scuola elementare"…).
 * Ogni voce: icona | nome IT | nome EN | filtro OpenStreetMap (alternative separate da " || ") | parole chiave IT/EN.
 * Una parola chiave che finisce con * vale come radice ("officin*" = officina, officine, officina meccanica…).
 * Le voci "fuel" e "parking" rimandano alle categorie già presenti (benzina con i prezzi, parcheggi gratis/a pagamento).
 */
object PoiDictionary {
    private val RAW = """
⛽|Benzina|Fuel|@fuel|benzin*,distributor*,carburant*,pompa di benzina,pompe di benzina,stazione di servizio,stazioni di servizio,stazione di benzina,rifornimento,gasolio,diesel,gpl,metano,gas station*,petrol station*,fuel*,filling station*
🔌|Ricarica EV|EV charging|["amenity"="charging_station"]|ricarica*,colonnin*,charging*,ev charger*,charger*
🅿️|Parcheggi|Parking|@parking|parchegg*,posteggi*,autorimess*,parking*,car park*,dove parcheggiare
🍝|Ristoranti|Restaurants|["amenity"="restaurant"]|ristorant*,trattori*,osteri*,restaurant*,dove mangiare,mangiare
🍕|Pizzerie|Pizzerias|["amenity"~"^(restaurant|fast_food)$"]["cuisine"~"pizza"]|pizz*
🍣|Sushi e giapponese|Sushi|["amenity"~"^(restaurant|fast_food)$"]["cuisine"~"sushi|japanese"]|sushi,giappones*,japanese*
🥡|Cinese|Chinese|["amenity"~"^(restaurant|fast_food)$"]["cuisine"~"chinese"]|cines*,chinese*
🥙|Kebab|Kebab|["amenity"~"^(restaurant|fast_food)$"]["cuisine"~"kebab"]|kebab*
🍔|Hamburger e fast food|Burgers & fast food|["amenity"="fast_food"]|hamburger*,burger*,fast food,paninotec*,panini,rosticceri*,tavola calda,takeaway,take away
☕|Bar e caffè|Cafés & bars|["amenity"~"^(cafe|bar|pub)$"]|bar,caff*,cafe*,coffee*,pub,pubs,birreri*,enotec*,wine bar,colazione,aperitiv*
🍦|Gelaterie|Ice cream|["amenity"="ice_cream"] || ["shop"="ice_cream"]|gelat*,ice cream*
🧁|Pasticcerie|Pastry shops|["shop"~"^(pastry|confectionery|chocolate)$"]|pasticceri*,pastry*,dolci,cioccolat*
🥖|Panetterie|Bakeries|["shop"="bakery"]|panett*,panific*,forno,forni,fornai*,bakery*,bakeries,pane
🥩|Macellerie|Butchers|["shop"="butcher"]|macell*,butcher*,salumeri*
🐟|Pescherie|Fishmongers|["shop"="seafood"]|pescheri*,pescivendol*,fishmonger*,seafood shop
🥦|Frutta e verdura|Greengrocers|["shop"~"^(greengrocer|farm)$"]|fruttivendol*,ortofrutt*,frutta e verdura,frutta,verdur*,greengrocer*
🧀|Gastronomie|Delicatessen|["shop"~"^(deli|cheese)$"]|gastronomi*,formagg*,casei*,deli,delicatessen
🍷|Enoteche e cantine|Wine shops|["shop"~"^(wine|alcohol)$"] || ["craft"="winery"]|vino,vini,cantin*,winery,wineries,wine shop*,liquor*
🛒|Supermercati|Supermarkets|["shop"~"^(supermarket|convenience)$"]|supermerc*,supermarket*,alimentar*,grocery,groceries,minimarket*,discount,spesa
🏬|Centri commerciali|Malls|["shop"~"^(mall|department_store)$"]|centro commerciale,centri commerciali,mall,malls,shopping,grande magazzino,grandi magazzini,outlet*
🧺|Mercati|Markets|["amenity"="marketplace"]|mercato,mercati,market,markets
💊|Farmacie|Pharmacies|["amenity"="pharmacy"]|farmaci*,pharmac*,drugstore*,parafarmaci*
🏥|Ospedali|Hospitals|["amenity"="hospital"]|ospedal*,pronto soccorso,hospital*,emergency room,er
🏨|Cliniche e ambulatori|Clinics|["amenity"~"^(clinic|doctors)$"] || ["healthcare"~"^(clinic|centre|laboratory)$"]|clinic*,poliambulator*,ambulatori*,casa di cura,laboratorio analisi,analisi
🩺|Medici|Doctors|["amenity"="doctors"] || ["healthcare"="doctor"]|medic*,dottor*,doctor*,guardia medica,pediatr*
🦷|Dentisti|Dentists|["amenity"="dentist"] || ["healthcare"="dentist"]|dentist*,odontoiatr*
🐾|Veterinari|Vets|["amenity"="veterinary"]|veterinar*,vet,vets
👓|Ottici|Opticians|["shop"="optician"]|ottic*,optician*,occhiali
🧑‍⚕️|Fisioterapisti|Physiotherapists|["healthcare"~"^(physiotherapist|alternative|psychotherapist)$"]|fisioterap*,osteopat*,physio*,psicolog*
👮|Polizia e carabinieri|Police|["amenity"="police"]|polizia,carabinier*,police,questur*,vigili urbani,polizia locale,guardia di finanza
🚒|Vigili del fuoco|Fire stations|["amenity"="fire_station"]|pompieri,vigili del fuoco,fire station*
📮|Poste|Post offices|["amenity"="post_office"]|poste,posta,ufficio postale,uffici postali,post office*
🏦|Banche|Banks|["amenity"="bank"]|banc*,bank,banks
🏧|Bancomat|ATMs|["amenity"="atm"] || ["amenity"="bank"]["atm"="yes"]|bancomat,atm,atms,sportello,prelievo,cash machine*
⛪|Chiese|Churches|["amenity"="place_of_worship"]["religion"!~"muslim|jewish|buddhist|hindu"]|chies*,church*,parrocchi*,duomo,cattedral*,basilic*,santuari*,messa,cappell*,cathedral*,chapel*
🕌|Moschee|Mosques|["amenity"="place_of_worship"]["religion"="muslim"]|mosche*,mosque*
🕍|Sinagoghe|Synagogues|["amenity"="place_of_worship"]["religion"="jewish"]|sinagog*,synagogue*
🪦|Cimiteri|Cemeteries|["landuse"="cemetery"] || ["amenity"="grave_yard"]|cimiter*,cemeter*
🧒|Asili e scuole dell'infanzia|Kindergartens|["amenity"~"^(kindergarten|childcare)$"]|asil*,scuola materna,scuole materne,materna,nido,scuola dell'infanzia,infanzia,kindergarten*,nursery,nurseries,preschool*
🏫|Scuole elementari|Primary schools|["amenity"="school"]["name"~"elementar|primari|primary",i] || ["amenity"="school"]["isced:level"~"1"]|scuola elementare,scuole elementari,elementar*,scuola primaria,scuole primarie,primary school*,elementary school*
🏫|Scuole medie|Middle schools|["amenity"="school"]["name"~"media|medie|secondaria di primo|middle",i] || ["amenity"="school"]["isced:level"~"2"]|scuola media,scuole medie,medie,secondaria di primo grado,middle school*
🏫|Scuole superiori|High schools|["amenity"="school"]["name"~"liceo|superior|istituto tecnico|istituto professionale|itis|ipsia|itc|high school",i] || ["amenity"="school"]["isced:level"~"3"]|scuola superiore,scuole superiori,superiori,lice*,istituto tecnico,istituti tecnici,istituto professionale,high school*
🏫|Scuole|Schools|["amenity"="school"]|scuol*,school*,istituto,istituti
🎓|Università|Universities|["amenity"~"^(university|college)$"]|universit*,politecnic*,ateneo,atenei,facolt*,college*
🚗|Autoscuole|Driving schools|["amenity"="driving_school"]|autoscuol*,scuola guida,driving school*
🎼|Scuole di musica e lingue|Music & language schools|["amenity"~"^(music_school|language_school|dancing_school)$"]|scuola di musica,scuole di musica,conservatori*,scuola di lingue,scuola di danza,music school*,language school*
📚|Biblioteche|Libraries|["amenity"="library"]|bibliotec*,library,libraries
🏛️|Musei|Museums|["tourism"~"^(museum|gallery)$"]|muse*,museum*,galleri*,pinacotec*,mostra,mostre,art gallery
🔭|Osservatori e planetari|Observatories|["man_made"="observatory"] || ["amenity"="planetarium"]|osservatori*,observator*,planetari*,astronomic*
🎬|Cinema|Cinemas|["amenity"="cinema"]|cinema*,multisala,movie theat*
🎭|Teatri|Theatres|["amenity"="theatre"]|teatr*,theatre*,theater*,auditorium
🪩|Discoteche e locali|Nightclubs|["amenity"="nightclub"]|discotec*,nightclub*,night club*,locali notturni
🎰|Casinò|Casinos|["amenity"="casino"]|casino,casinò
🛏️|Hotel e alloggi|Hotels|["tourism"~"^(hotel|guest_house|hostel|motel|apartment|chalet)$"]|hotel*,albergh*,albergo,alloggi*,b&b,bed and breakfast,bnb,pension*,ostell*,hostel*,motel*,dormire,agriturism*,affittacamere,guest house*
⛺|Campeggi e aree camper|Campsites|["tourism"~"^(camp_site|caravan_site)$"]|campegg*,camping*,campsite*,area camper,aree camper,sosta camper,area sosta
🏔️|Rifugi e bivacchi|Mountain huts|["tourism"~"^(alpine_hut|wilderness_hut)$"] || ["amenity"="shelter"]|rifug*,bait*,bivacc*,malga,malghe,alpine hut*,mountain hut*,hut,huts,shelter*
🌄|Punti panoramici|Viewpoints|["tourism"="viewpoint"]|belvedere,punto panoramico,punti panoramici,panoram*,viewpoint*,vista
📸|Attrazioni|Sights|["tourism"~"^(attraction|artwork)$"] || ["historic"~"^(monument|memorial|ruins|archaeological_site|castle|fort)$"]|attrazion*,monument*,cosa vedere,da vedere,sightseeing,sights,attraction*,rovine,scavi,archeologic*
🏰|Castelli|Castles|["historic"~"^(castle|fort|tower)$"]|castell*,castle*,fortezz*,forte,rocca,torre,torri
ℹ️|Informazioni turistiche|Tourist info|["tourism"="information"]["information"~"office|visitor_centre"]|informazioni turistiche,ufficio turistico,uffici turistici,info point,infopoint,pro loco,tourist info*,tourist office*,visitor cent*
🏖️|Spiagge e stabilimenti|Beaches|["natural"="beach"] || ["leisure"="beach_resort"]|spiagg*,beach*,lido,lidi,stabiliment*,bagni marini
🌳|Parchi e giardini|Parks|["leisure"~"^(park|garden|nature_reserve)$"]|parco,parchi,giardin*,park,parks,garden*,riserva naturale,area verde
🛝|Parchi giochi|Playgrounds|["leisure"="playground"]|parco giochi,parchi giochi,area giochi,giochi per bambini,playground*
🐶|Aree cani|Dog parks|["leisure"="dog_park"]|area cani,aree cani,sgambat*,dog park*
🏊|Piscine|Swimming pools|["leisure"~"^(swimming_pool|water_park)$"]["access"!="private"] || ["leisure"="sports_centre"]["sport"~"swimming"]|piscin*,swimming pool*,pool,acquapark,parco acquatico,water park*
🏋️|Palestre|Gyms|["leisure"="fitness_centre"] || ["leisure"="sports_centre"]["sport"~"fitness"]|palestr*,gym,gyms,fitness,crossfit
🏟️|Impianti sportivi|Sports facilities|["leisure"~"^(sports_centre|stadium|pitch|track)$"]["name"]|stadio,stadi,campo sportivo,campi sportivi,centro sportivo,centri sportivi,impianto sportivo,impianti sportivi,campo da calcio,calcetto,palazzetto,stadium*,sports cent*
🎾|Tennis e padel|Tennis & padel|["leisure"~"^(pitch|sports_centre)$"]["sport"~"tennis|padel"]|tennis,padel
⛳|Golf|Golf|["leisure"="golf_course"]|golf
🧗|Arrampicata|Climbing|["sport"~"climbing"]|arrampicat*,climbing,falesi*,palestra di roccia,boulder*
🐎|Maneggi|Horse riding|["leisure"="horse_riding"] || ["sport"="equestrian"]|manegg*,equitazione,cavall*,horse riding,stable*
🎿|Sci e impianti di risalita|Ski lifts|["aerialway"~"^(station|cable_car|gondola|chair_lift)$"] || ["landuse"="winter_sports"]|sci,piste da sci,impianti di risalita,impianti sciistici,skilift,seggiovi*,funivi*,cabinovi*,ovovi*,ski lift*,ski resort*,skipass
🎿|Noleggio sci|Ski rental|["shop"~"^(ski|rental)$"] || ["shop"="sports"]["name"~"ski|sci|noleggio|rent",i] || ["amenity"="ski_rental"]|noleggio sci,noleggi sci,ski rental*,ski hire,noleggio snowboard,snowboard
🚲|Noleggio bici|Bike rental|["amenity"="bicycle_rental"] || ["shop"="bicycle"]["service:bicycle:rental"="yes"]|noleggio bici*,bike rental*,bike sharing,noleggio e-bike,e-bike
🚙|Autonoleggi|Car rental|["amenity"="car_rental"]|autonolegg*,noleggio auto,noleggio furgoni,car rental*,rent a car,car hire
⛵|Noleggio barche e sport d'acqua|Boat & water sports|["amenity"="boat_rental"] || ["shop"~"^(water_sports|scuba_diving|surf|boat)$"] || ["leisure"="sports_centre"]["sport"~"sailing|canoe|kayak|kitesurfing|windsurfing|surfing|scuba_diving|rowing"] || ["club"="sport"]["sport"~"sailing|canoe|kayak|kitesurfing|windsurfing|surfing|rowing"]|noleggio barche,noleggio barca,noleggio vela,noleggio kayak,noleggio canoe,noleggio canoa,noleggio sup,noleggio gommoni,noleggio pedalò,vela,kayak*,canoa,canoe,kitesurf*,windsurf*,surf,sup,diving,immersioni,sub,boat rental*,sailing*,circolo velico,circolo nautico,scuola vela
⚓|Porti e marine|Marinas|["leisure"~"^(marina|slipway)$"] || ["harbour"="yes"]|porto,porti,porto turistico,porticciol*,marina,marinas,harbour*,harbor*,scivolo barche,darsen*
🧸|Giocattoli|Toy shops|["shop"~"^(toys|games)$"]|giocattol*,toy,toys,toy shop*,toy store*,giochi
🛋️|Casa e arredamento|Home & furniture|["shop"~"^(houseware|furniture|interior_decoration|kitchen|bed|household_linen|lighting|carpet|curtain)$"]|casaling*,negozio per la casa,negozi per la casa,articoli per la casa,arredament*,mobili,mobilific*,furniture,houseware*,home store*,home goods,cucine,materass*
🔨|Ferramenta e fai da te|Hardware & DIY|["shop"~"^(hardware|doityourself|paint|trade|tool_hire)$"]|ferrament*,brico*,fai da te,hardware*,diy,colorific*,vernici,materiali edili,edilizia
🌱|Vivai e garden|Garden centres|["shop"~"^(garden_centre|florist|agrarian)$"]|vivai*,garden center,garden centre,fiorist*,fiorai*,fiori,florist*,piante,agrari*,consorzio agrario
💻|Elettronica e telefonia|Electronics|["shop"~"^(electronics|computer|mobile_phone|hifi|appliance)$"]|elettronic*,computer*,telefoni*,cellulari,smartphone*,elettrodomestic*,electronics,phone shop*,mobile phone*
👕|Abbigliamento|Clothes|["shop"~"^(clothes|boutique|fashion_accessories)$"]|abbigliament*,vestiti,vestit*,clothes,clothing,boutique*,moda
👟|Scarpe|Shoes|["shop"="shoes"]|scarp*,calzatur*,shoes,shoe shop*,calzolai*
⚽|Articoli sportivi|Sports shops|["shop"~"^(sports|outdoor|fishing|hunting)$"]|articoli sportivi,negozio sportivo,negozi sportivi,negozio di sport,sport shop*,sports shop*,outdoor,caccia e pesca,pesca sportiva
📖|Librerie|Bookshops|["shop"="books"]|librer*,bookshop*,bookstore*,libri
✏️|Cartolerie|Stationery|["shop"~"^(stationery|copyshop)$"]|cartoleri*,cartolibreri*,copisteri*,stationery,fotocopie,stampa
🚬|Tabacchi|Tobacconists|["shop"~"^(tobacco|e-cigarette)$"]|tabacc*,tobacco*,sigarett*,sali e tabacchi
📰|Edicole|Newsagents|["shop"~"^(newsagent|kiosk)$"]|edicol*,giornalai*,giornali,newsagent*,kiosk*
💍|Gioiellerie|Jewellers|["shop"~"^(jewelry|watches)$"]|gioielleri*,gioiell*,orefic*,orolog*,jewel*
🎁|Regali e souvenir|Gifts|["shop"~"^(gift|souvenir)$"]|regal*,souvenir*,gift*,articoli da regalo
🧴|Profumerie ed erboristerie|Cosmetics|["shop"~"^(cosmetics|perfumery|chemist|herbalist)$"]|profumeri*,erborister*,cosmetic*,chemist*,drogheri*
💈|Parrucchieri ed estetica|Hair & beauty|["shop"~"^(hairdresser|beauty)$"]|parrucchier*,barbier*,barber*,hairdresser*,hair salon*,estetist*,centro estetico,centri estetici,beauty*,unghie,nails
💆|Terme e spa|Spas|["leisure"~"^(sauna|spa)$"] || ["amenity"~"^(public_bath|spa)$"] || ["tourism"="spa_resort"]|terme,terma*,spa,spas,sauna*,centro benessere,centri benessere,wellness
🧺|Lavanderie|Laundries|["shop"~"^(laundry|dry_cleaning)$"]|lavanderi*,lavasecco,tintori*,laundr*,dry clean*,lavatrici
🔧|Officine e gommisti|Car repair|["shop"~"^(car_repair|tyres|car_parts)$"] || ["craft"="car_repair"]|officin*,meccanic*,autofficin*,autoriparaz*,auto riparazion*,riparazione auto,garage*,elettraut*,carrozzeri*,carrozzier*,gommist*,pneumatici,gomme,ricambi auto,autoricambi,car repair*,mechanic*,tyre*,tire shop*,body shop*
🏍️|Moto: officine e negozi|Motorcycle shops|["shop"~"^(motorcycle|motorcycle_repair)$"]|moto,motocicl*,officina moto,concessionario moto,motorcycle*,motorbike*,scooter
🚲|Negozi e officine bici|Bike shops|["shop"="bicycle"] || ["amenity"="bicycle_repair_station"]|negozio bici*,negozi bici*,ciclist*,biciclett*,bici,ciclofficin*,riparazione bici*,bike shop*,bicycle*
🚿|Autolavaggi|Car washes|["amenity"="car_wash"]|autolavagg*,lavaggio auto,car wash*,lavaggio
🚘|Concessionari auto|Car dealers|["shop"="car"]|concessionari*,auto usate,autosalon*,car dealer*,vendita auto
🔍|Centri revisione|Vehicle inspection|["amenity"="vehicle_inspection"]|revision*,centro revisioni,centri revisioni,collaudo,vehicle inspection,mot
🚰|Idraulici|Plumbers|["craft"~"^(plumber|hvac)$"]|idraulic*,termoidraulic*,plumber*,caldai*
💡|Elettricisti|Electricians|["craft"="electrician"]|elettricist*,electrician*
🪚|Falegnami e fabbri|Carpenters & locksmiths|["craft"~"^(carpenter|joiner|locksmith|blacksmith|metal_construction|key_cutter)$"] || ["shop"="locksmith"]|falegnam*,fabbr*,carpenter*,locksmith*,chiavi,duplicazione chiavi,serrature
🎨|Imbianchini e muratori|Painters & builders|["craft"~"^(painter|builder|tiler|roofer|plasterer|stonemason|glaziery)$"]|imbianchin*,murator*,impresa edile,imprese edili,piastrellist*,vetrai*,painter*,builder*
🌿|Giardinieri|Gardeners|["craft"="gardener"]|giardinier*,gardener*
✂️|Sarti e calzolai|Tailors & cobblers|["craft"~"^(tailor|shoemaker|dressmaker)$"] || ["shop"="tailor"]|sart*,sartori*,tailor*,ciabattin*,riparazione scarpe,cobbler*
⚖️|Avvocati|Lawyers|["office"="lawyer"]|avvocat*,studio legale,studi legali,legale,lawyer*,attorney*,law firm*
📜|Notai|Notaries|["office"="notary"]|notai*,notaio,studio notarile,studi notarili,notary,notaries
📐|Geometri, architetti, ingegneri|Surveyors, architects, engineers|["office"~"^(surveyor|architect|engineer)$"]|geometr*,architett*,ingegner*,studio tecnico,studi tecnici,surveyor*,architect*,engineer*
🧮|Commercialisti|Accountants|["office"~"^(accountant|tax_advisor|financial_advisor)$"]|commercialist*,ragionier*,consulente fiscale,caf,accountant*,tax advis*
🛡️|Assicurazioni|Insurance|["office"="insurance"]|assicurazion*,assicurator*,insurance*
🏠|Agenzie immobiliari|Estate agents|["office"="estate_agent"]|agenzia immobiliare,agenzie immobiliari,immobiliar*,estate agent*,real estate*
✈️|Agenzie viaggi|Travel agencies|["shop"="travel_agency"]|agenzia viaggi,agenzie viaggi,agenzia di viaggi,travel agen*
🏢|Aziende e uffici|Companies|["office"]|aziend*,uffici,ufficio,impresa,imprese,ditt*,compan*,office*
🏛️|Comuni e uffici pubblici|Town halls|["amenity"~"^(townhall|public_building)$"] || ["office"="government"]|comune,municipio,municipi,town hall*,anagrafe,ufficio comunale,uffici comunali,prefettura,agenzia delle entrate,inps
⚖️|Tribunali|Courthouses|["amenity"="courthouse"]|tribunal*,courthouse*,giudice di pace
🏳️|Ambasciate e consolati|Embassies|["office"="diplomatic"] || ["amenity"="embassy"]|ambasciat*,consolat*,embass*,consulate*
🚻|Bagni pubblici|Toilets|["amenity"="toilets"]|bagni,bagno,bagni pubblici,wc,toilet*,servizi igienici,restroom*
🚰|Fontanelle|Drinking water|["amenity"="drinking_water"] || ["amenity"="fountain"]["drinking_water"="yes"]|fontanell*,fontana,fontane,acqua potabile,acqua,drinking water,water fountain*
🧺|Aree picnic|Picnic areas|["tourism"="picnic_site"] || ["leisure"="picnic_table"] || ["amenity"="bbq"]|picnic,pic nic,area picnic,aree picnic,barbecue,bbq,grigliat*
🚉|Stazioni ferroviarie|Train stations|["railway"~"^(station|halt)$"]|stazione,stazioni,stazione dei treni,stazione ferroviaria,treno,treni,train station*,railway station*
🚌|Fermate bus|Bus stops|["highway"="bus_stop"] || ["amenity"="bus_station"]|fermata,fermate,fermata bus,fermata autobus,autobus,bus,pullman,autostazion*,bus stop*,bus station*
🚇|Metro e tram|Metro & tram|["station"="subway"] || ["railway"~"^(subway_entrance|tram_stop)$"]|metro,metropolitan*,tram,subway*,underground
✈️|Aeroporti|Airports|["aeroway"~"^(aerodrome|terminal)$"]|aeroport*,airport*,aviosuperfic*
🚕|Taxi|Taxi|["amenity"="taxi"]|taxi,tassì
⛴️|Traghetti|Ferries|["amenity"="ferry_terminal"]|traghett*,imbarco,imbarchi,ferry,ferries
♻️|Isole ecologiche|Recycling|["amenity"~"^(recycling|waste_disposal|waste_transfer_station)$"]|isola ecologica,isole ecologiche,ecocentro,discaric*,rifiuti,riciclaggio,campane vetro,recycling*
🐕|Negozi per animali|Pet shops|["shop"="pet"] || ["shop"="pet_grooming"]|animali,negozio animali,negozi animali,toelettatur*,pet shop*,pet store*,mangimi
🖼️|Fotografi e tatuatori|Photo & tattoo|["shop"~"^(photo|tattoo|photo_studio)$"] || ["craft"="photographer"]|fotograf*,foto,tatuat*,tattoo*,photographer*
🎵|Strumenti musicali|Music shops|["shop"~"^(musical_instrument|music)$"]|strumenti musicali,negozio di musica,music shop*,dischi
⛽|Gas e bombole|Gas & LPG cylinders|["shop"="gas"]|bombol*,gas in bombole
📦|Corrieri e punti ritiro|Parcel points|["amenity"~"^(parcel_locker|post_box)$"] || ["office"="courier"]|locker,punto ritiro,punti ritiro,corrier*,cassetta postale,cassette postali,parcel*,amazon locker
🏕️|Aree attrezzate camper (scarico)|Motorhome services|["amenity"~"^(sanitary_dump_station|water_point)$"]|camper service,scarico camper,carico acqua,dump station*
""".trimIndent().lines().filter { it.isNotBlank() }

    private class Entry(val emoji: String, val it: String, val en: String, val filter: String, val exact: List<String>, val stems: List<String>)

    private fun norm(s: String): String = Normalizer.normalize(s.lowercase().trim(), Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "").replace(Regex("[^a-z0-9&' ]"), " ").replace(Regex("\\s+"), " ").trim()

    private val entries: List<Entry> by lazy {
        RAW.mapNotNull { line ->
            val p = line.split('|')
            // il filtro può contenere "|": le prime 3 colonne e l'ultima sono fisse, in mezzo c'è il filtro
            if (p.size < 5) return@mapNotNull null
            val kws = p.last().split(',').map { it.trim() }.filter { it.isNotEmpty() }
            Entry(p[0], p[1], p[2], p.subList(3, p.size - 1).joinToString("|"),
                kws.filter { !it.endsWith("*") }.map { norm(it) }, kws.filter { it.endsWith("*") }.map { norm(it.dropLast(1)) })
        }
    }

    private val FILLER = Regex("^(cerca |cercare |trova |trovami |dove (e|sono|c'e|trovo) |find |search |show me |nearest |closest )+|( (piu )?vicin[oaie]( a me)?| qui( vicino)?| nei dintorni| in zona| nearby| near me| around( me| here)?| aperto ora| aperti ora| open now)+$")
    private val ARTICLE = Regex("^(il |lo |la |i |gli |le |un |uno |una |the |a |an |dei |delle |degli )")

    /**
     * La categoria che corrisponde al testo scritto, oppure null se sembra un indirizzo o un nome.
     * È solo un suggerimento in più tra i risultati: gli indirizzi restano sempre cercabili.
     */
    fun match(text: String): PoiCategory? {
        var q = norm(text)
        if (q.length < 2 || q.any { it.isDigit() }) return null
        q = q.replace(FILLER, "").trim().replace(ARTICLE, "").trim()
        if (q.length < 2 || q.split(' ').size > 5) return null
        var best: Entry? = null
        var score = 0
        for (e in entries) {
            var s = 0
            for (k in e.exact) if (q == k) s = maxOf(s, 1000 + k.length)
            // frase esatta all'inizio ("scuola elementare statale")
            for (k in e.exact) if (k.contains(' ') && q.startsWith("$k ")) s = maxOf(s, 500 + k.length)
            for (k in e.stems) if (k.length >= 3 && q.startsWith(k) && q.length - k.length <= 14) s = maxOf(s, 100 + k.length * 10 - (q.length - k.length))
            if (s > score) { score = s; best = e }
        }
        val e = best ?: return null
        return when (e.filter) {
            "@fuel" -> Overpass.categories.first { it.id == "fuel" }
            "@parking" -> Overpass.categories.first { it.id == "parking" }
            else -> PoiCategory("q:" + e.it, e.it, e.en, e.emoji, e.filter)
        }
    }

    /** Ricerca libera per nome tra i luoghi vicini ("decathlon", "osteopata"…), quando nessuna categoria corrisponde. */
    fun byName(text: String): PoiCategory? {
        val t = text.trim().replace(Regex("\\s+"), " ")
        if (t.length < 3) return null
        val rx = t.replace(Regex("[\\\\\"\\[\\](){}.*+?^$|]"), ".")
        return PoiCategory("n:$t", "«$t»", "“$t”", "🔎", "[\"name\"~\"$rx\",i]")
    }
}
