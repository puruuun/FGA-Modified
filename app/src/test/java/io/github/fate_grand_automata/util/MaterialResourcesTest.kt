package io.github.fate_grand_automata.util

import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.scripts.enums.MaterialEnum
import kotlin.test.Test
import kotlin.test.assertEquals

class MaterialResourcesTest {
    @Test
    fun newV3107MaterialsResolveDrawableAndStringResources() {
        assertEquals(R.drawable.mat_pearl_of_genesis, MaterialEnum.PearlOfGenesis.drawable)
        assertEquals(R.string.mat_pearl_of_genesis, MaterialEnum.PearlOfGenesis.stringRes)
        assertEquals(R.drawable.mat_amber_of_dark_seas, MaterialEnum.AmberOfDarkSeas.drawable)
        assertEquals(R.string.mat_amber_of_dark_seas, MaterialEnum.AmberOfDarkSeas.stringRes)
    }
}
