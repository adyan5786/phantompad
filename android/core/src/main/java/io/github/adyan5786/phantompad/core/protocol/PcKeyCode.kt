package io.github.adyan5786.phantompad.core.protocol

enum class PcKeyCode(val code: Int) {
    NONE(0x0000),

    A(0x0001),
    B(0x0002),
    C(0x0003),
    D(0x0004),
    E(0x0005),
    F(0x0006),
    G(0x0007),
    H(0x0008),
    I(0x0009),
    J(0x000A),
    K(0x000B),
    L(0x000C),
    M(0x000D),
    N(0x000E),
    O(0x000F),
    P(0x0010),
    Q(0x0011),
    R(0x0012),
    S(0x0013),
    T(0x0014),
    U(0x0015),
    V(0x0016),
    W(0x0017),
    X(0x0018),
    Y(0x0019),
    Z(0x001A),

    DIGIT_0(0x0020),
    DIGIT_1(0x0021),
    DIGIT_2(0x0022),
    DIGIT_3(0x0023),
    DIGIT_4(0x0024),
    DIGIT_5(0x0025),
    DIGIT_6(0x0026),
    DIGIT_7(0x0027),
    DIGIT_8(0x0028),
    DIGIT_9(0x0029),

    F1(0x0030),
    F2(0x0031),
    F3(0x0032),
    F4(0x0033),
    F5(0x0034),
    F6(0x0035),
    F7(0x0036),
    F8(0x0037),
    F9(0x0038),
    F10(0x0039),
    F11(0x003A),
    F12(0x003B),

    ESCAPE(0x0040),
    ENTER(0x0041),
    TAB(0x0042),
    SPACE(0x0043),
    BACKSPACE(0x0044),
    DELETE(0x0045),
    INSERT(0x0046),
    HOME(0x0047),
    END(0x0048),
    PAGE_UP(0x0049),
    PAGE_DOWN(0x004A),
    CAPS_LOCK(0x004B),
    PRINT_SCREEN(0x004C),

    ARROW_UP(0x0050),
    ARROW_DOWN(0x0051),
    ARROW_LEFT(0x0052),
    ARROW_RIGHT(0x0053),

    MINUS(0x0060),
    EQUAL(0x0061),
    BRACKET_LEFT(0x0062),
    BRACKET_RIGHT(0x0063),
    BACKSLASH(0x0064),
    SEMICOLON(0x0065),
    QUOTE(0x0066),
    BACKQUOTE(0x0067),
    COMMA(0x0068),
    PERIOD(0x0069),
    SLASH(0x006A),

    CONTROL_LEFT(0x0070),
    CONTROL_RIGHT(0x0071),
    SHIFT_LEFT(0x0072),
    SHIFT_RIGHT(0x0073),
    ALT_LEFT(0x0074),
    ALT_RIGHT(0x0075),
    META_LEFT(0x0076),
    META_RIGHT(0x0077),

    VOLUME_MUTE(0x0080),
    VOLUME_DOWN(0x0081),
    VOLUME_UP(0x0082),
    MEDIA_PLAY_PAUSE(0x0083),
    MEDIA_STOP(0x0084),
    MEDIA_NEXT(0x0085),
    MEDIA_PREV(0x0086);

    companion object {
        fun isDefinedCode(code: Int): Boolean =
            (code in 0x0001..0x001A) ||
                (code in 0x0020..0x0029) ||
                (code in 0x0030..0x003B) ||
                (code in 0x0040..0x004C) ||
                (code in 0x0050..0x0053) ||
                (code in 0x0060..0x006A) ||
                (code in 0x0070..0x0077) ||
                (code in 0x0080..0x0086)

        fun fromCode(code: Int): PcKeyCode? {
            if (!isDefinedCode(code)) return null
            val list = entries
            for (i in list.indices) {
                val entry = list[i]
                if (entry.code == code) return entry
            }
            return null
        }
    }
}
