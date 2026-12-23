package com.thekozugroup.popcornstash.feature.settings

import com.thekozugroup.popcornstash.data.api.StashJson
import com.thekozugroup.popcornstash.data.api.TranscodingOverview

/** Handwritten server wire format, independent of the Android serializers. */
internal object TranscodingFixtures {
    const val policy = """{"enabled":true,"codec":"av1","quality":"high","compute":"hardware"}"""
    const val savings = """{"videos":82,"original_bytes":125000000000,"current_bytes":72500000000,"saved_bytes":52500000000,"percent":42.0}"""
    const val empty = """{"videos":0,"original_bytes":0,"current_bytes":0,"saved_bytes":0,"percent":0}"""
    const val encoding = """{"id":"one","item_id":"v1","title":"Paper Boats","state":"encoding","progress":0.42,
        "library_id":"films","library_name":"Movies","encoder":"Intel GPU · AV1","message":null,
        "original_bytes":7500000000,"result_bytes":null,"saved_bytes":0,"updated_at":1760400120}"""
    const val verifying = """{"id":"two","title":"The Observatory","state":"verifying","progress":0.86,
        "library_id":"series","library_name":"Shows","encoder":"CPU · H.265","updated_at":1760400130}"""
    const val complete = """{"id":"three","title":"Evening Walk","state":"complete","progress":1,
        "library_id":"films","library_name":"Movies","original_bytes":4000000000,"result_bytes":2800000000,
        "saved_bytes":1200000000,"updated_at":1760400040}"""
    const val kept = """{"id":"four","title":"Coastal Trail","state":"skipped","library_id":"films","library_name":"Movies",
        "message":"The converted file was not smaller.","updated_at":1760400010}"""
    const val detail = """{"policy":$policy,"pending":4,"savings":$savings,"jobs":[],"encoders":[]}"""
    const val overview = """{
        "libraries":[
            {"id":"films","name":"Movies","policy":$policy,"pending":4,"savings":$savings},
            {"id":"series","name":"Shows","policy":{"enabled":true,"codec":"hevc","quality":"balanced","compute":"auto"},
             "pending":0,"savings":{"videos":8,"original_bytes":15000000000,"current_bytes":15000000000,"saved_bytes":0,"percent":0}},
            {"id":"family","name":"Home Videos","policy":{"enabled":false,"codec":"av1","quality":"small","compute":"cpu"},
             "pending":0,"savings":$empty}],
        "jobs":[$encoding,$verifying,$complete,$kept],
        "savings":{"videos":90,"original_bytes":140000000000,"current_bytes":87500000000,"saved_bytes":52500000000,"percent":37.5},
        "generated_at":1760400140,"future_field":"ignored"
    }"""
    val data get() = StashJson.decodeFromString(TranscodingOverview.serializer(), overview)
}
