package com.nuvio.tv.core.usenet

enum class VideoConfidence { CONFIRMED, LIKELY, UNVERIFIED }

data class NzbIndexVideo(
    val name: String,
    val confidence: VideoConfidence,
    val format: String?,
    val resolution: String?,
    val archive: String?,
    val complete: Boolean?,
    val needsDetails: Boolean
) {
    companion object {
        private val quoted = Regex("\"([^\"]+)\"")
        private val yenc = Regex("""(?i)\s+yenc\b.*""")
        private val video = Regex("""(?i)\.(${UsenetSelection.videoExtensions.joinToString("|")})(?![\p{L}\p{N}])""")
        private val resolutionTag = Regex("""(?i)(?<!\d)(?:4320|2160|1440|1080|720|576|480|360)[pi](?![a-z0-9])|(?<![a-z0-9])[48]k(?![a-z0-9])""")
        private val release = Regex("""(?i)(?<![a-z0-9])(?:[xh][ ._-]?26[45]|hevc|av1|web[ ._-]?(?:dl|rip)|blu[ ._-]?ray|b[dr]rip|dvdrip|remux|s\d{1,3}e\d{1,3})(?![a-z0-9])""")
        private val archiveTag = Regex("""(?i)\.(rar|[r-z]\d{2,3}|7z|zip|iso|(?!(?:19|20)\d\d\b)\d{3,5})(?=$|[\s"'\])]|[.]\d{3,5}\b)""")
        private val sample = Regex("""(?i)(?:^|[^a-z0-9])(?:samples?|screenshots?|proof)(?:\d+)?(?:$|[^a-z0-9])""")
        private val sidecar = Regex("""(?i)\.(?:par2?|sfv|srr|nzb|nfo|txt|log|md5|sha1|srt|sub|ass|idx|jpe?g|png|gif|webp|bmp|pdf|epub|mp3|flac|wav|exe)(?=$|[\s"'\])])""")
        private val multiple = Regex("""\[\d+/0*([1-9]\d+|[2-9])\]""")

        private fun filename(subject: String): String =
            quoted.findAll(subject).lastOrNull()?.groupValues?.get(1) ?: yenc.replace(subject, "").trim()

        private fun supporting(name: String) = sample.containsMatchIn(name) || sidecar.containsMatchIn(name)

        /** The first subject is often a PAR2 or sample. Only a complete file list can rule out the rest. */
        internal fun inspect(post: NzbIndexCollection): NzbIndexVideo? {
            val labels = listOfNotNull(post.title, post.name, post.subject).filter(String::isNotBlank)
            val files = post.files.orEmpty()
            val payload = files.mapNotNull { file ->
                val subject = file.filename ?: file.name ?: file.subject ?: return@mapNotNull null
                val name = filename(subject)
                if (supporting(name)) null else listOfNotNull(name, file.subject, file.name).distinct()
            }
            val hasMore = (post.fileCount ?: files.size) > files.size.coerceAtLeast(1) ||
                (post.fileCount == null && files.isEmpty() && labels.any(multiple::containsMatchIn))
            if (files.isNotEmpty() && payload.isEmpty() && !hasMore) return null
            val primary = post.name ?: post.subject ?: post.title
            val supportFirst = primary?.let { supporting(filename(it)) } == true
            if (files.isEmpty() && supportFirst && !hasMore) return null

            val names = payload.flatten() + labels.filterNot { supporting(filename(it)) }
            val mainVideo = names.firstOrNull(video::containsMatchIn)
            val format = mainVideo?.let { video.find(it)!!.groupValues[1].uppercase() }
            val volume = names.firstNotNullOfOrNull { archiveTag.find(it)?.groupValues?.get(1)?.lowercase() }
            val archive = when {
                volume == null -> null
                volume == "7z" -> "7z"
                volume == "zip" || volume == "iso" -> volume.uppercase()
                volume.first().isDigit() -> "split"
                else -> "RAR"
            }
            val evidence = names + labels.filterNot(sample::containsMatchIn)
            val resolution = evidence.firstNotNullOfOrNull { resolutionTag.find(it)?.value }
            val confidence = when {
                format != null -> VideoConfidence.CONFIRMED
                resolution != null || evidence.any(release::containsMatchIn) -> VideoConfidence.LIKELY
                else -> VideoConfidence.UNVERIFIED
            }
            val display = mainVideo?.let(::filename) ?: post.title ?: payload.firstOrNull()?.first()
                ?: primary?.let(::filename) ?: return null
            if (display.isBlank()) return null
            return NzbIndexVideo(display, confidence, format, resolution, archive, post.complete,
                needsDetails = files.isEmpty() && post.fileCount != 1 && format == null &&
                    (archive == null || confidence == VideoConfidence.UNVERIFIED))
        }
    }
}
