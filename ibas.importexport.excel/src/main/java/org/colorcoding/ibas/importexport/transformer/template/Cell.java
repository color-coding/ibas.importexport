package org.colorcoding.ibas.importexport.transformer.template;

import org.apache.poi.ss.util.CellReference;

/**
 * 模板-数据区，属性值
 * 
 * @author Niuren.Zhu
 *
 */
public class Cell extends Area<Property> {
	public static final String DEFAULT_NAME = "DATA_CELL";

	public Cell() {
		this.setName(DEFAULT_NAME);
	}

	@Override
	public int getIndex() {
		if (this.getParent() instanceof Property) {
			Property parent = (Property) this.getParent();
			if (parent != null) {
				return 0;
			}
		}
		return -1;
	}

	// 多表导入时行数据按首表重排，保留原始列供错误定位。
	private String sheetName;
	private int sourceColumn;

	void setSource(String sheetName, int column) {
		this.sheetName = sheetName;
		this.sourceColumn = column;
	}

	String sourceAddress() {
		return sheetName + "!" + new CellReference(getStartingRow(), sourceColumn).formatAsString();
	}

	private java.lang.Object value;

	public final java.lang.Object getValue() {
		return value;
	}

	public final void setValue(java.lang.Object value) {
		this.value = value;
	}

	@Override
	public String toString() {
		return String.format("{cell: %s}", super.toString());
	}
}
