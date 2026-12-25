package app.meshmap.preferences

/**
 * Цвета бойцов. Подобраны так, чтобы каждый был виден и на тёмной, и на светлой карте и отличался от остальных.
 * Красного и рыжего нет: ими отмечены мёртвые, враги и раненые.
 *
 * Между телефонами ходит номер цвета, поэтому порядок менять нельзя, а новые цвета добавляются в конец.
 */
public enum class UnitColor(public val argb: Long) {
    Blue(0xFF3F6AE8),
    Azure(0xFF0A94E0),
    Sea(0xFF007890),
    Teal(0xFF009C9C),
    Emerald(0xFF3C9C6C),
    Green(0xFF488400),
    Olive(0xFF908440),
    Swamp(0xFF6C786C),
    Beige(0xFF9C8478),
    Gray(0xFF787890),
    Pink(0xFFFC3C9C),
    Magenta(0xFFC024A8),
    Plum(0xFF9C6078),
    Lilac(0xFFA878D8),
    Violet(0xFF8A3CFC),
    ;

    public companion object {
        /** Из чего выбирают. Болотного и серого здесь больше нет, но у тех, кто выбрал их раньше, они остаются. */
        public val CHOICE: List<UnitColor> = entries - setOf(Swamp, Gray)

        /** Номера идут по кругу: любой номер, пришедший по сети, означает какой-то цвет. */
        public fun of(number: Int): UnitColor = entries[number.mod(entries.size)]
    }
}
