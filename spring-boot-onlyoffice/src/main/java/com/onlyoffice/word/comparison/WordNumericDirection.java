package com.onlyoffice.word.comparison;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 使用完整数字文本判断新版相对原稿的变化，保留十进制精度。@author WangYunL */
public enum WordNumericDirection {
    /** 新版数值更大。 */
    INCREASED("increased", "数值变大"),
    /** 新版数值更小。 */
    DECREASED("decreased", "数值变小"),
    /** 两份文档的数值相同。 */
    EQUAL("equal", "数值相同"),
    /** 格式、数量或后缀不能直接比较。 */
    INCOMPARABLE("incomparable", "无法比较");

    private static final Pattern SCALAR = Pattern.compile("^([+-]?)(?:([0-9]+)(?:\\.([0-9]*))?|\\.([0-9]+))"
        + "(?:e([+-]?[0-9]+))?([%‰])?$", Pattern.CASE_INSENSITIVE);
    private static final char FULL_WIDTH_FIRST = '\uFF01';
    private static final char FULL_WIDTH_LAST = '\uFF5E';
    private static final int WIDTH_OFFSET = FULL_WIDTH_FIRST - '!';
    private static final int ZERO_SIGN = 0;
    private static final char ZERO_DIGIT = '0';
    private static final BigInteger MAX_SCALE_GAP = BigInteger.valueOf(256);
    private static final int MAX_PLAIN_LENGTH = 128;
    private static final String PERCENT = "%";
    private static final String PERMILLE = "‰";
    public final String code;
    public final String label;

    WordNumericDirection(String code, String label) {
        this.code = code;
        this.label = label;
    }

    public static WordNumericDirection between(String original, String revised) {
        Scalar before = scalar(original);
        Scalar after = scalar(revised);
        if (before == null || after == null || !before.unit.equals(after.unit)) {
            return INCOMPARABLE;
        }
        int order = compare(before, after);
        if (order == 0) {
            return EQUAL;
        }
        return order < 0 ? INCREASED : DECREASED;
    }

    /** 精确计算新版减原稿；过大的阶码差保留方向，避免为显示值展开大量零。@author WangYunL */
    public static String difference(String original, String revised) {
        Scalar before = scalar(original);
        Scalar after = scalar(revised);
        if (before == null || after == null || !before.unit.equals(after.unit)) {
            return "";
        }
        if (compare(before, after) == 0) {
            return formatDifference(BigDecimal.ZERO, before.unit);
        }
        if (before.sign != ZERO_SIGN && after.sign != ZERO_SIGN
            && before.scale().subtract(after.scale()).abs().compareTo(MAX_SCALE_GAP) > 0) {
            return "";
        }
        try {
            BigDecimal amount;
            if (before.sign == ZERO_SIGN) {
                amount = after.decimal();
            } else if (after.sign == ZERO_SIGN) {
                amount = before.decimal().negate();
            } else {
                amount = after.decimal().subtract(before.decimal());
            }
            return formatDifference(amount.stripTrailingZeros(), before.unit);
        } catch (ArithmeticException ignored) {
            // 极端科学计数指数不在定点数的可表示范围，方向仍由有效数字比较得到。@author WangYunL
            return "";
        }
    }

    private static String formatDifference(BigDecimal amount, String unit) {
        String value = Math.abs((long) amount.scale()) + amount.precision() <= MAX_PLAIN_LENGTH
            ? amount.toPlainString() : amount.toString();
        String suffix = PERCENT.equals(unit) ? " 个百分点" : PERMILLE.equals(unit) ? " 个千分点" : "";
        return (amount.signum() > 0 ? "+" : "") + value + suffix;
    }

    private static Scalar scalar(String value) {
        if (value == null) {
            return null;
        }
        Matcher matcher = SCALAR.matcher(normalizeWidth(value).trim());
        if (!matcher.matches()) {
            return null;
        }
        String whole = orEmpty(matcher.group(2));
        String fraction = matcher.group(3) == null ? orEmpty(matcher.group(4)) : matcher.group(3);
        String exponent = matcher.group(5);
        String unit = orEmpty(matcher.group(6));
        String raw = whole + fraction;
        int first = 0;
        while (first < raw.length() && raw.charAt(first) == ZERO_DIGIT) {
            first++;
        }
        if (first == raw.length()) {
            return new Scalar(ZERO_SIGN, BigInteger.ZERO, "", unit);
        }
        BigInteger magnitude = (exponent == null ? BigInteger.ZERO : new BigInteger(exponent))
            .add(BigInteger.valueOf(whole.length() - first));
        int sign = "-".equals(matcher.group(1)) ? -1 : 1;
        return new Scalar(sign, magnitude, raw.substring(first), unit);
    }

    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String normalizeWidth(String value) {
        char[] characters = value.toCharArray();
        for (int index = 0; index < characters.length; index++) {
            char current = characters[index];
            if (current >= FULL_WIDTH_FIRST && current <= FULL_WIDTH_LAST) {
                characters[index] = (char) (current - WIDTH_OFFSET);
            } else if (current == '\u3000') {
                characters[index] = ' ';
            } else if (current == '−') {
                characters[index] = '-';
            }
        }
        return new String(characters);
    }

    private static int compare(Scalar before, Scalar after) {
        if (before.sign != after.sign) {
            return Integer.compare(before.sign, after.sign);
        }
        if (before.sign == 0) {
            return 0;
        }
        int order = before.magnitude.compareTo(after.magnitude);
        if (order != 0) {
            return order * before.sign;
        }
        int length = Math.max(before.digits.length(), after.digits.length());
        for (int index = 0; index < length; index++) {
            int difference = digit(before.digits, index) - digit(after.digits, index);
            if (difference != 0) {
                return difference * before.sign;
            }
        }
        return 0;
    }

    private static char digit(String value, int index) {
        return index < value.length() ? value.charAt(index) : ZERO_DIGIT;
    }

    /** 有效数字和十进制数量级分开存放，避免展开长指数。@author WangYunL */
    private static final class Scalar {
        private final int sign;
        private final BigInteger magnitude;
        private final String digits;
        private final String unit;

        private Scalar(int sign, BigInteger magnitude, String digits, String unit) {
            this.sign = sign;
            this.magnitude = magnitude;
            this.digits = digits;
            this.unit = unit;
        }

        private BigInteger scale() {
            return BigInteger.valueOf(digits.length()).subtract(magnitude);
        }

        private BigDecimal decimal() {
            if (sign == ZERO_SIGN) {
                return BigDecimal.ZERO;
            }
            BigInteger unscaled = new BigInteger(digits).multiply(BigInteger.valueOf(sign));
            return new BigDecimal(unscaled, scale().intValueExact());
        }
    }
}
