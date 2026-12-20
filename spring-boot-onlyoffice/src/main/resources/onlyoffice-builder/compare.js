// 服务端已在首行打开原稿，后续 API 在已加载的原稿上下文生成 Word 原生修订。@author WangYunL
var revised = builderJS.OpenTmpFile(Argument["revised"]);
if (!revised.IsValid()) {
    throw new Error("修改稿打开失败");
}
if (typeof Api.CompareDocuments === "function") {
    Api.CompareDocuments(revised);
} else {
    // 较早版本的 Document Builder 提供相同的官方比较入口。@author WangYunL
    AscCommonWord.CompareDocuments(Api, revised);
}
revised.Close();
builder.SaveFile("docx", "comparison.docx");
builder.CloseFile();
