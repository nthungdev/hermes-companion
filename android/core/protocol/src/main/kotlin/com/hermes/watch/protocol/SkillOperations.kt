package com.hermes.watch.protocol

/** A skill the gateway lists. Both values are display text: a name in a prompt does not run the skill. */
data class GatewaySkill(val name: String, val category: String)

/**
 * The read-only part of `skills.manage`. Implementations check [GatewayFeature.SKILLS_LIST] and send
 * only `action=list`: nothing here installs, edits or runs a skill.
 */
interface SkillOperations {
    /** The skills of the profile the connection is signed in to. */
    suspend fun listSkills(): GatewayOpResult<List<GatewaySkill>> = GatewayOpResult.Unavailable
}
