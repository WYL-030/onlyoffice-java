/** 与工作台 Word 统计保持相同的汉字、其他字母数字词组划分。@author WangYunL 2026-12-20 */
const han = /\p{Script=Han}/u;
const letterOrDigit = /[\p{L}\p{Nd}]/u;
const combining = /\p{M}/u;
const space = /\s/u;

/**
 * 按 Unicode 码点遍历文本，行结束符只计行数，CRLF 视作一次换行。
 * @param {string} text 当前解码后的原文或选区。
 * @returns {object} 字数、汉字、其他词组、含空白及不含空白字符数和物理行数。
 * @author WangYunL 2026-12-20
 */
export function textPreviewCounts(text) {
    let characters = 0;
    let nonWhitespace = 0;
    let hanCharacters = 0;
    let otherWords = 0;
    let lines = 1;
    let inWord = false;
    let previous = '';
    for (const char of text) {
        if (char === '\r' || (char === '\n' && previous !== '\r')) lines++;
        previous = char;
        if (char !== '\r' && char !== '\n') characters++;
        if (space.test(char)) {
            inWord = false;
            continue;
        }
        nonWhitespace++;
        if (han.test(char)) {
            hanCharacters++;
            inWord = false;
        } else if (letterOrDigit.test(char)) {
            if (!inWord) otherWords++;
            inWord = true;
        } else if (!combining.test(char)) {
            inWord = false;
        }
    }
    return { words: hanCharacters + otherWords, hanCharacters, otherWords, characters, nonWhitespace, lines };
}
