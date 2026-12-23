package com.onlyoffice.workbook.copy;

import org.apache.poi.ss.util.CellReference;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTPane;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTSelection;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTSheetView;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTSheetViews;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTWorksheet;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.STPane;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.STPaneState;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/** 只更新受影响工作表的窗格与相应选区，提高不同阅读窗口中的一致性。@author WangYunL */
final class WorkbookFreezeSheetViews {
    private static final String TOP_LEFT = "A1";

    private WorkbookFreezeSheetViews() {
    }

    static void apply(CTWorksheet sheet, int rows, int columns, int viewCount) {
        CTSheetViews views = sheet.isSetSheetViews() ? sheet.getSheetViews() : sheet.addNewSheetViews();
        Set<Long> configured = new HashSet<>(views.sizeOfSheetViewArray());
        for (CTSheetView view : views.getSheetViewList()) {
            configured.add(view.getWorkbookViewId());
            freeze(view, rows, columns);
        }
        for (long index = 0; index < viewCount; index++) {
            if (!configured.contains(index)) {
                CTSheetView view = views.addNewSheetView();
                view.setWorkbookViewId(index);
                freeze(view, rows, columns);
            }
        }
    }

    private static void freeze(CTSheetView view, int rows, int columns) {
        if (view.isSetPane()) {
            view.unsetPane();
        }
        view.getSelectionList().clear();
        view.setTopLeftCell(TOP_LEFT);
        if (rows == 0 && columns == 0) {
            select(view, STPane.TOP_LEFT, TOP_LEFT);
            return;
        }
        CTPane pane = view.addNewPane();
        pane.setState(STPaneState.FROZEN);
        String firstScrollable = new CellReference(rows, columns).formatAsString();
        pane.setTopLeftCell(firstScrollable);
        if (rows > 0) {
            pane.setYSplit(rows);
        }
        if (columns > 0) {
            pane.setXSplit(columns);
        }
        if (rows > 0 && columns > 0) {
            pane.setActivePane(STPane.BOTTOM_RIGHT);
            select(view, STPane.TOP_RIGHT, new CellReference(0, columns).formatAsString());
            select(view, STPane.BOTTOM_LEFT, new CellReference(rows, 0).formatAsString());
        } else {
            pane.setActivePane(rows > 0 ? STPane.BOTTOM_LEFT : STPane.TOP_RIGHT);
        }
        select(view, pane.getActivePane(), firstScrollable);
    }

    private static void select(CTSheetView view, STPane.Enum pane, String cell) {
        CTSelection selection = view.addNewSelection();
        selection.setPane(pane);
        selection.setActiveCell(cell);
        selection.setSqref(Collections.singletonList(cell));
    }
}
