package me.rerere.rikkahub.data.remote

import me.rerere.rikkahub.data.model.Sponsor
import okhttp3.OkHttpClient

interface SponsorAPI {
    suspend fun getSponsors(): List<Sponsor>

    companion object {
        /** 社区衍生版不拉取上游赞助商列表，直接返回空列表。 */
        fun create(@Suppress("UNUSED_PARAMETER") httpClient: OkHttpClient): SponsorAPI =
            object : SponsorAPI {
                override suspend fun getSponsors(): List<Sponsor> = emptyList()
            }
    }
}
