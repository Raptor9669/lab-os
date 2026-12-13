package com.labos.testkit.synthetic

/** A name in Latin script and in Devanagari, as people in north India write it. */
internal data class ScriptedName(
    val latin: String,
    val devanagari: String,
)

/**
 * Common names across the communities the first labs serve, in both scripts. Devanagari follows
 * everyday Hindi spelling, without the optional nukta.
 */
internal object IndianNames {
    val female: List<ScriptedName> =
        names(
            "Priya" to "प्रिया",
            "Anjali" to "अंजलि",
            "Pooja" to "पूजा",
            "Neha" to "नेहा",
            "Sunita" to "सुनीता",
            "Kavita" to "कविता",
            "Rekha" to "रेखा",
            "Meena" to "मीना",
            "Asha" to "आशा",
            "Geeta" to "गीता",
            "Lakshmi" to "लक्ष्मी",
            "Savitri" to "सावित्री",
            "Shalini" to "शालिनी",
            "Divya" to "दिव्या",
            "Ritu" to "रितु",
            "Nisha" to "निशा",
            "Aarti" to "आरती",
            "Komal" to "कोमल",
            "Sapna" to "सपना",
            "Kiran" to "किरण",
            "Fatima" to "फातिमा",
            "Ayesha" to "आयशा",
            "Harpreet" to "हरप्रीत",
            "Simran" to "सिमरन",
            "Mary" to "मैरी",
        )

    val male: List<ScriptedName> =
        names(
            "Rahul" to "राहुल",
            "Amit" to "अमित",
            "Rajesh" to "राजेश",
            "Suresh" to "सुरेश",
            "Ramesh" to "रमेश",
            "Vijay" to "विजय",
            "Sanjay" to "संजय",
            "Anil" to "अनिल",
            "Sunil" to "सुनील",
            "Deepak" to "दीपक",
            "Manoj" to "मनोज",
            "Ravi" to "रवि",
            "Arjun" to "अर्जुन",
            "Rohit" to "रोहित",
            "Vikram" to "विक्रम",
            "Mohit" to "मोहित",
            "Ashok" to "अशोक",
            "Mukesh" to "मुकेश",
            "Imran" to "इमरान",
            "Mohammed" to "मोहम्मद",
            "Harish" to "हरीश",
            "Gurpreet" to "गुरप्रीत",
            "Joseph" to "जोसेफ",
            "Karan" to "करण",
            "Aditya" to "आदित्य",
        )

    val family: List<ScriptedName> =
        names(
            "Sharma" to "शर्मा",
            "Verma" to "वर्मा",
            "Gupta" to "गुप्ता",
            "Singh" to "सिंह",
            "Kumar" to "कुमार",
            "Agarwal" to "अग्रवाल",
            "Yadav" to "यादव",
            "Jain" to "जैन",
            "Chauhan" to "चौहान",
            "Mishra" to "मिश्रा",
            "Pandey" to "पांडे",
            "Tiwari" to "तिवारी",
            "Saxena" to "सक्सेना",
            "Malhotra" to "मल्होत्रा",
            "Kapoor" to "कपूर",
            "Arora" to "अरोड़ा",
            "Bansal" to "बंसल",
            "Khan" to "खान",
            "Qureshi" to "कुरैशी",
            "Ansari" to "अंसारी",
            "Rawat" to "रावत",
            "Negi" to "नेगी",
            "Bhatia" to "भाटिया",
            "Chaudhary" to "चौधरी",
            "Thakur" to "ठाकुर",
            "Joshi" to "जोशी",
            "Nair" to "नायर",
            "Das" to "दास",
        )

    private fun names(vararg pairs: Pair<String, String>): List<ScriptedName> =
        pairs.map { (latin, devanagari) -> ScriptedName(latin, devanagari) }
}

/** Real pincodes in Delhi, Gurugram, Noida, Ghaziabad and Faridabad, where the first labs are. */
internal object NcrPincodes {
    private val byCity: Map<String, String> =
        mapOf(
            "Delhi" to
                """
                110001 110003 110005 110006 110007 110009 110016 110017 110018 110019 110024 110025 110027 110034
                110044 110048 110051 110053 110058 110059 110063 110065 110070 110075 110085 110092 110096
                """,
            "Gurugram" to "122001 122002 122003 122004 122011 122015 122017 122018",
            "Noida" to "201301 201303 201304 201307 201309 201310",
            "Ghaziabad" to "201001 201002 201010 201012 201014 201017",
            "Faridabad" to "121001 121002 121003 121004 121006 121007",
        )

    val all: List<String> = byCity.values.flatMap { it.trim().split(Regex("""\s+""")) }
}
