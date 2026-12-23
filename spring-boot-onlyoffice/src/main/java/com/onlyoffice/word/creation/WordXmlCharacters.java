package com.onlyoffice.word.creation;

/** 以 Unicode 码点判断 Word XML 可保存的字符。@author WangYunL */
public final class WordXmlCharacters {
    private WordXmlCharacters() {
    }

    public static boolean allows(int code) {
        return code == '\n' || code == '\t' || code == '\r' || (code >= 0x20 && code <= 0xd7ff)
            || (code >= 0xe000 && code <= 0xfffd) || (code >= 0x10000 && code <= Character.MAX_CODE_POINT);
    }
}
