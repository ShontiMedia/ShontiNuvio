package com.nuvio.tv.domain.model

import androidx.compose.runtime.Immutable

/** What a person did in a title; the person page shows one of these at a time. */
enum class PersonRole {
    ACTING,
    DIRECTING,
    WRITING,
    PRODUCING,
    /** Everything else behind the camera: music, editing, photography and so on. */
    CREW;

    companion object {
        /** The role a TMDB crew [job] stands for. Only real directors count as directing, not their assistants. */
        fun ofCrewJob(job: String?): PersonRole {
            val name = job?.trim()?.lowercase().orEmpty()
            return when {
                name in DIRECTOR_JOBS -> DIRECTING
                name in WRITER_JOBS -> WRITING
                name.endsWith("producer") -> PRODUCING
                else -> CREW
            }
        }

        private val DIRECTOR_JOBS = setOf("director", "co-director", "series director")
        private val WRITER_JOBS = setOf(
            "writer", "co-writer", "screenplay", "story", "teleplay", "author", "novel", "book", "characters",
            "original story", "original concept", "creator", "series creator", "created by", "comic book", "graphic novel", "short story",
            "theatre play", "adaptation", "dialogue", "scenario writer", "head of story", "staff writer", "idea",
        )
    }
}

@Immutable
data class PersonRoleCredits(
    val role: PersonRole,
    val movies: List<MetaPreview>,
    val series: List<MetaPreview>,
)

/** The role the page opens on: behind the camera when the person was opened as crew, acting otherwise. */
fun initialPersonRole(roles: List<PersonRoleCredits>, preferCrew: Boolean): PersonRole? {
    val crew = roles.firstOrNull { it.role != PersonRole.ACTING }?.role
    val acting = roles.firstOrNull { it.role == PersonRole.ACTING }?.role
    return if (preferCrew) crew ?: acting else acting ?: crew
}
