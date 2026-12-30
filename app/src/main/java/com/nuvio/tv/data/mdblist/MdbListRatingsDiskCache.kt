package com.nuvio.tv.data.mdblist

import com.nuvio.tv.data.cache.LookupDisk
import com.nuvio.tv.data.cache.lookup
import com.nuvio.tv.domain.model.MDBListRatings

/** One cache file per media ID. The old whole-library JSON held only replaceable ratings. */
internal class MdbListRatingsDiskCache(disk: LookupDisk) {
    private val ratings = disk.lookup<MDBListRatings>("mdblist", 32)

    fun peek(key: String) = ratings.peek(key)
    suspend fun get(key: String) = ratings.load(key)
    suspend fun put(key: String, value: MDBListRatings) = ratings.save(key, value)
}
