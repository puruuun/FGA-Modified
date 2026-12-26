package io.github.fate_grand_automata.scripts.capture

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

@Serializable
data class ChangeSource(val group: Group, val path: String? = null, val script: Boolean = false) {
    @Serializable(with = GroupSerializer::class)
    enum class Group { GiftBox, Shop, Summon, Lottery, Enhancement, ApRecovery, ManualQuest, Missions, Login, Other }

    object GroupSerializer : KSerializer<Group> {
        override val descriptor: SerialDescriptor =
            PrimitiveSerialDescriptor("ChangeSource.Group", PrimitiveKind.STRING)
        override fun serialize(encoder: Encoder, value: Group) = encoder.encodeString(value.name)
        override fun deserialize(decoder: Decoder): Group {
            val name = decoder.decodeString()
            return Group.entries.firstOrNull { it.name == name } ?: Group.Other
        }
    }

    companion object
}
