// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.domain

/**
 * How ShootBox looks for one signed-in user. It is theirs alone and never reaches clients: the galleries of a share
 * link use the [Branding] of the organization. [accentColor] is null while the user takes the theme's own accent.
 */
data class UserAppearance(
    val theme: Theme = Theme.DARK,
    val accentColor: String? = null,
)
