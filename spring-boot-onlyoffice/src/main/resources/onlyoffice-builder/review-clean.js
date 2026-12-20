// 在授权快照上按用户选择处理修订和批注，输出独立清稿。@author WangYunL
var document = Api.GetDocument();
document.SetTrackRevisions(false);
if (Argument["accept"] === true || Argument["accept"] === "true") {
    document.AcceptAllRevisionChanges();
} else if (Argument["accept"] === false || Argument["accept"] === "false") {
    document.RejectAllRevisionChanges();
} else {
    throw new Error("Missing revision choice");
}
if (Argument["removeComments"] === true || Argument["removeComments"] === "true") {
    var comments = document.GetAllComments();
    for (var index = comments.length - 1; index >= 0; index--) {
        comments[index].Delete();
    }
}
document.SetTrackRevisions(false);
builder.SaveFile("docx", "clean.docx");
builder.CloseFile();
