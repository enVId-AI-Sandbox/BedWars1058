package com.andrei1058.bedwars.support.version.v26_R3

import com.andrei1058.bedwars.api.arena.team.ITeam
import com.andrei1058.bedwars.api.arena.team.TeamColor
import com.andrei1058.bedwars.support.version.v26_R2.v26_R2
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin

/**
 * Version specific fixes for 26.3+ (inherited by [v26_R4]).
 *
 * Minecraft 26.3 introduced `<color>_WOOL_SLAB` and `<color>_WOOL_STAIRS`. Their material names contain
 * `"_WOOL"`, so [com.andrei1058.bedwars.support.version.v1_18_R2.v1_18_R2]'s `contains("_WOOL")` check
 * would replace them with full wool blocks instead of the team-colored slab or stair variant.
 */
@Suppress("ClassName", "unused")
open class v26_R3(plugin: Plugin, name: String) : v26_R2(plugin, name) {

    override fun colourItem(itemStack: ItemStack?, bedWarsTeam: ITeam): ItemStack? {
        if (itemStack == null) return null
        val colored = teamWoolVariant(itemStack.type.name, bedWarsTeam.getColor())
        if (colored != null) {
            return ItemStack(colored, itemStack.amount)
        }
        return super.colourItem(itemStack, bedWarsTeam)
    }

    override fun setBlockTeamColor(block: Block, teamColor: TeamColor) {
        val colored = teamWoolVariant(block.type.name, teamColor)
        if (colored != null) {
            val oldData = block.blockData.asString
            val bracket = oldData.indexOf('[')
            if (bracket != -1) {
                block.blockData = Bukkit.createBlockData(colored.key.toString() + oldData.substring(bracket))
                return
            }
            block.type = colored
            return
        }
        super.setBlockTeamColor(block, teamColor)
    }

    private fun teamWoolVariant(materialName: String, teamColor: TeamColor): Material? {
        val suffix = when {
            materialName.endsWith("_WOOL_SLAB") -> "_SLAB"
            materialName.endsWith("_WOOL_STAIRS") -> "_STAIRS"
            else -> return null
        }
        return Material.getMaterial(teamColor.woolMaterial().name + suffix)
    }
}
