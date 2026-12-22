// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
extension SharedPorts {
    static let catalogPorts = SharedPorts(
        run: CatalogPorts.run,
        rows: """
        builtin-home-row-visible-by-default|personal-discovery/home-row-visible
        continue-series-ids-skips-active-resume-and-hidden|personal-discovery/continue-series-ids
        continue-series-items-prefers-progress-and-skips-finished|personal-discovery/continue-series-items
        movie-rec-rows-dedup-and-skip-missing|personal-discovery/movie-recommendation-rows
        movie-rec-title-actor|personal-discovery/movie-recommendation-title
        movie-rec-title-blank-baseline|personal-discovery/movie-recommendation-title
        movie-rec-title-director|personal-discovery/movie-recommendation-title
        movie-rec-title-liked-item|personal-discovery/movie-recommendation-title
        movie-rec-title-recently-played|personal-discovery/movie-recommendation-title
        music-instant-mix-seed-priority|personal-discovery/music-instant-mix-seed
        music-most-played-albums-aggregates-song-play-counts|personal-discovery/music-most-played-albums
        music-most-played-artists-aggregates-album-artists-with-fallback|personal-discovery/music-most-played-artists
        optional-home-row-hidden-beats-enabled|personal-discovery/home-row-visible
        optional-home-row-off-by-default|personal-discovery/home-row-visible
        optional-home-row-on-when-enabled|personal-discovery/home-row-visible
        search-suggestions-falls-back-to-next-up|personal-discovery/search-suggestions
        search-suggestions-merges-unwatched-and-deduplicates|personal-discovery/search-suggestions
        toggle-enabled-optional-row-off|personal-discovery/toggle-home-row
        toggle-optional-row-on-and-off|personal-discovery/toggle-home-row
        top-cast-keeps-at-most-two-faces-per-single-title|personal-discovery/top-cast
        top-cast-ranks-by-appearances-then-headshot-then-role|personal-discovery/top-cast
        top-genres-ranks-by-distinct-title-frequency|personal-discovery/top-genres
        unwatched-genre-picks-excludes-played-resumed-missing-and-excluded|personal-discovery/unwatched-genre-picks
        """)
}
