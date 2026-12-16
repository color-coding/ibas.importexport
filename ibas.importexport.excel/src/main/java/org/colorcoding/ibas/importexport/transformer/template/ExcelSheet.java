package org.colorcoding.ibas.importexport.transformer.template;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.ResolverStyle;
import java.time.temporal.ChronoField;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.util.CellReference;

import org.colorcoding.ibas.bobas.common.DateTimes;
import org.colorcoding.ibas.bobas.common.Decimals;
import org.colorcoding.ibas.bobas.common.Numbers;
import org.colorcoding.ibas.bobas.data.DataConvert;
import org.colorcoding.ibas.bobas.data.DateTime;
import org.colorcoding.ibas.bobas.i18n.I18N;

/** 两种读取器共享的工作表映射。按首张数据表的列坐标存储数据，每张表独立维护父行。 */
final class ExcelSheet {
	// Excel 支持的最后一天为 9999-12-31。
	private static final int LAST_EXCEL_DATE = 2958465;
	// 1900 与 1904 两种日期系统的序列值相差 1462 天。
	private static final int DATE_1904_OFFSET = 1462;
	private static final DateTimeFormatter DATE_FORMAT = new DateTimeFormatterBuilder()
			.appendPattern("uuuu-M-d['T'H:m[:s[.SSS]]]").parseDefaulting(ChronoField.HOUR_OF_DAY, 0)
			.toFormatter().withResolverStyle(ResolverStyle.STRICT);

	private final Template template;
	private final String name;
	private final boolean date1904;
	private final boolean first;
	private final List<Object> objects = new ArrayList<>();
	private final Map<Integer, Property> columns = new HashMap<>();
	private final List<Integer> unboundObjects = new ArrayList<>();
	private int firstColumn;
	private int width;
	private int row;
	private int headerRow = -1;
	private boolean marked;
	private Cell[] values;
	private Cell[][] parents;
	private int[] parentIndex;
	private int[] subtreeEnd;

	ExcelSheet(Template template, String name, boolean date1904) {
		this.template = template;
		this.name = name;
		this.date1904 = date1904;
		this.first = template.getHead() == null;
	}

	void startRow(int row) {
		this.row = row;
	}

	int headerRow() {
		return headerRow;
	}

	boolean inHeader() {
		return parents == null;
	}

	void header(int column, String label, String note) throws ResolvingException {
		try {
			readBinding(column, label, note);
		} catch (ClassNotFoundException e) {
			throw new ResolvingException(e);
		}
	}

	private String cellAddress(int column) {
		return new CellReference(row, column).formatAsString();
	}

	private void readBinding(int column, String label, String note) throws ClassNotFoundException, ResolvingException {
		if (headerRow < 0) {
			if (note == null) {
				return;
			}
			// 无模板标识的附表可以跳过，有残缺绑定的表仍需报错。
			if (note.startsWith("type: Head") || note.startsWith("type: Object") || note.startsWith("type: Property")) {
				marked = true;
			}
			Head head = new Head();
			if (!head.resolvingNotes(note)) {
				return;
			}
			headerRow = row;
			if (first) {
				head.setStartingRow(row);
				head.setEndingRow(row);
				template.setHead(head);
				template.setName(head.getName());
				template.setStartingColumn(0);
				template.setStartingRow(row);
				template.setDescription(name);
			} else if (!head.bindingNotes().equals(template.getHead().bindingNotes())) {
				throw new IllegalArgumentException(I18N.prop("msg_ie_excel_mismatch", name));
			}
		} else if (row == headerRow + 1) {
			Object object = new Object();
			if (note != null && object.resolvingNotes(note)) {
				object.setStartingRow(row);
				object.setEndingRow(row + 1);
				object.setStartingColumn(column);
				objects.add(object);
				if (first) {
					template.addObject(object);
				}
			} else if (note != null && note.startsWith("type: Object")) {
				throw new ResolvingException(I18N.prop("msg_ie_excel_binding", name, cellAddress(column)));
			} else if (label != null && !label.isBlank()) {
				unboundObjects.add(column);
			}
		} else if (row == headerRow + 2) {
			Property property = new Property();
			if (note != null && property.resolvingNotes(note)) {
				property.setStartingColumn(column);
				property.setEndingColumn(column);
				property.setStartingRow(row);
				property.setEndingRow(row);
				columns.put(column, property);
			} else if (note != null && note.startsWith("type: Property")) {
				throw new ResolvingException(I18N.prop("msg_ie_excel_binding", name, cellAddress(column)));
			}
		}
	}

	static void requireTemplate(Template template) throws ResolvingException {
		if (template.getHead() == null) {
			throw new ResolvingException(I18N.prop("msg_ie_no_template"));
		}
	}

	void finish() {
		if (inHeader() && (marked || headerRow >= 0)) {
			throw new IllegalArgumentException(I18N.prop("msg_ie_excel_incomplete", name));
		}
	}

	private void bind() {
		if (objects.isEmpty() || columns.isEmpty() || !objects.get(0).getName().equals(template.getHead().getName())
				|| objects.get(0).getBindingClass() != template.getHead().getBindingClass()) {
			throw new IllegalArgumentException(I18N.prop("msg_ie_excel_incomplete", name));
		}
		firstColumn = objects.get(0).getStartingColumn();
		width = Collections.max(columns.keySet()) + 1;
		for (int column : unboundObjects) {
			if (column >= firstColumn && column < width) {
				String address = new CellReference(headerRow + 1, column).formatAsString();
				throw new IllegalArgumentException(I18N.prop("msg_ie_excel_binding", name, address));
			}
		}
		Object[] original = template.getObjects();
		if (!first && original.length != objects.size()) {
			throw new IllegalArgumentException(I18N.prop("msg_ie_excel_mismatch", name));
		}
		if (columns.keySet().stream().anyMatch(col -> col < firstColumn)) {
			throw new IllegalArgumentException(I18N.prop("msg_ie_excel_incomplete", name));
		}
		bindColumns(original);
		if (first) {
			template.setEndingColumn(width - 1);
			template.getHead().setEndingColumn(width - 1);
			Data data = new Data();
			data.setStartingRow(row + 1);
			data.setStartingColumn(0);
			data.setEndingColumn(width - 1);
			data.setColumnCount(width);
			template.setDatas(data);
		} else {
			objects.clear();
			objects.addAll(Arrays.asList(original));
		}
		values = new Cell[template.getDatas().getColumnCount()];
		bindParents();
	}

	private void bindColumns(Object[] original) {
		for (int index = 0; index < objects.size(); index++) {
			Object object = objects.get(index);
			int start = object.getStartingColumn();
			int end = index + 1 < objects.size() ? objects.get(index + 1).getStartingColumn() : width;
			if (start >= end) {
				throw new IllegalArgumentException(I18N.prop("msg_ie_excel_incomplete", name));
			}
			Map<String, Property> expected = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
			if (first) {
				object.setEndingColumn(end - 1);
				object.setProperties(new Property[end - start]);
			} else {
				if (!original[index].bindingNotes().equals(object.bindingNotes())) {
					throw new IllegalArgumentException(I18N.prop("msg_ie_excel_mismatch", name));
				}
				for (Property property : original[index].getProperties()) {
					if (property != null) {
						expected.put(property.getName(), property);
					}
				}
			}
			for (int col = start; col < end; col++) {
				Property property = columns.get(col);
				if (property == null) {
					continue;
				}
				if (first) {
					if (expected.put(property.getName(), property) != null) {
						throw new IllegalArgumentException(I18N.prop("msg_ie_excel_duplicate", name, property.getName()));
					}
					property.setParent(object);
					object.getProperties()[col - start] = property;
				} else {
					Property target = expected.remove(property.getName());
					if (target == null || target.getBindingClass() != property.getBindingClass()) {
						throw new IllegalArgumentException(I18N.prop("msg_ie_excel_property", name, property.getName()));
					}
					columns.put(col, target);
				}
			}
			if (first && expected.isEmpty()) {
				throw new IllegalArgumentException(I18N.prop("msg_ie_excel_incomplete", name));
			}
			if (!first && !expected.isEmpty()) {
				throw new IllegalArgumentException(I18N.prop("msg_ie_excel_missing", name, String.join(", ", expected.keySet())));
			}
		}
	}

	private void bindParents() {
		parents = new Cell[objects.size()][];
		parentIndex = new int[objects.size()];
		subtreeEnd = new int[objects.size()];
		for (int index = 0; index < objects.size(); index++) {
			if (index > 0) {
				String path = objects.get(index).getName();
				String parent = objects.get(parentIndex[index]).getName();
				int split = path.lastIndexOf(Template.PROPERTY_PATH_SEPARATOR);
				if (split < 0 || !parent.equals(path.substring(0, split))) {
					throw new IllegalArgumentException(I18N.prop("msg_ie_excel_incomplete", name));
				}
			}
			String prefix = objects.get(index).getName() + Template.PROPERTY_PATH_SEPARATOR;
			int end = index + 1;
			while (end < objects.size() && objects.get(end).getName().startsWith(prefix)) {
				parentIndex[end] = index;
				end++;
			}
			subtreeEnd[index] = end;
		}
	}

	Class<?> type(int column) {
		Property property = columns.get(column);
		return property == null ? null : property.getBindingClass();
	}

	private Property binding(int column) {
		// 仅检查当前工作表的绑定范围，允许在范围外填写辅助信息。
		if (column >= firstColumn && column < width && !columns.containsKey(column)) {
			throw new IllegalArgumentException(I18N.prop("msg_ie_excel_binding", name, cellAddress(column)));
		}
		return columns.get(column);
	}

	void cellError(int column) {
		Property property = binding(column);
		if (property != null) {
			String address = cellAddress(column);
			throw new IllegalArgumentException(I18N.prop("msg_ie_excel_error_value", name, address, property.getName()));
		}
	}

	void value(int column, String text) {
		if (text == null || text.isEmpty()) {
			return;
		}
		Property property = binding(column);
		if (property == null) {
			return;
		}
		try {
			Cell cell = new Cell();
			cell.setParent(property);
			cell.setSource(name, column);
			cell.setStartingRow(row);
			cell.setEndingRow(row);
			cell.setStartingColumn(property.getStartingColumn());
			cell.setEndingColumn(property.getStartingColumn());
			cell.setValue(convert(property.getBindingClass(), text));
			values[property.getStartingColumn()] = cell;
		} catch (RuntimeException e) {
			String address = cellAddress(column);
			throw new IllegalArgumentException(I18N.prop("msg_ie_excel_cell", name, address,
					property.getName(), property.getBindingClass().getSimpleName()), e);
		}
	}

	private java.lang.Object convert(Class<?> type, String value) {
		if (type == Boolean.class) {
			if ("1".equals(value) || "0".equals(value)) {
				return "1".equals(value);
			}
			if (!"true".equalsIgnoreCase(value) && !"false".equalsIgnoreCase(value)) {
				throw new IllegalArgumentException(I18N.prop("msg_ie_invalid_data"));
			}
		}
		if (type == Integer.class || type == Short.class || type == Long.class) {
			// Excel 数值可能带有小数位，只接受没有小数部分的值。
			return DataConvert.convert(type, new BigDecimal(value).longValueExact());
		}
		if (type == BigInteger.class) {
			return new BigDecimal(value).toBigIntegerExact();
		}
		if (type == DateTime.class) {
			if (Numbers.isNumeric(value)) {
				double serial = Double.parseDouble(value);
				int last = date1904 ? LAST_EXCEL_DATE - DATE_1904_OFFSET : LAST_EXCEL_DATE;
				if (!Double.isFinite(serial) || serial < 0 || serial >= last + 1) {
					throw new IllegalArgumentException(I18N.prop("msg_ie_invalid_data"));
				}
				return DateTimes.valueOf(DateUtil.getJavaDate(serial, date1904));
			}
			LocalDateTime parsed = LocalDateTime.parse(value.replace('/', '-').replace(' ', 'T'), DATE_FORMAT);
			return DateTimes.valueOf(parsed.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli());
		}
		if (type == BigDecimal.class) {
			// 先校验数字格式，避免非法文本被当作零。
			boolean percent = value.endsWith("%");
			BigDecimal decimal = new BigDecimal(percent ? value.substring(0, value.length() - 1).trim() : value);
			return Decimals.valueOf(percent ? decimal.movePointLeft(2) : decimal);
		}
		return DataConvert.convert(type, value);
	}

	void endRow() throws ResolvingException {
		if (inHeader()) {
			if (headerRow >= 0 && row >= headerRow + 2) {
				bind();
			}
			return;
		}
		// 仅在同一行含有下级数据且父级匹配时复用父级。叶子行即使重复也保留。
		for (int index = 0; index < objects.size(); index++) {
			Object object = objects.get(index);
			int start = object.getStartingColumn();
			int end = object.getEndingColumn() + 1;
			if (!hasValue(start, end)) {
				continue;
			}
			int last = objects.get(subtreeEnd[index] - 1).getEndingColumn() + 1;
			if (hasValue(end, last) && sameParent(index, start, end)) {
				continue;
			}
			if (index == 0) {
				template.beforeRoot();
			} else if (parents[parentIndex[index]] == null) {
				// 后续表可能调整过列序，报错时使用当前工作表的实际列。
				int column = columns.entrySet().stream()
						.filter(entry -> entry.getValue().getParent() == object
								&& values[entry.getValue().getStartingColumn()] != null)
						.mapToInt(Map.Entry::getKey).min().orElse(start);
				String address = cellAddress(column);
				throw new ResolvingException(I18N.prop("msg_ie_excel_orphan", name, address,
						objects.get(parentIndex[index]).getName()));
			}
			Arrays.fill(parents, index, subtreeEnd[index], null);
			Cell[] target = template.getDatas().createRow();
			System.arraycopy(values, start, target, start, end - start);
			if (end < last) {
				parents[index] = target;
			}
		}
		Arrays.fill(values, null);
	}

	private boolean hasValue(int start, int end) {
		for (int col = start; col < end; col++) {
			if (values[col] != null) {
				return true;
			}
		}
		return false;
	}

	private boolean sameParent(int index, int start, int end) {
		Cell[] previous = parents[index];
		if (previous == null) {
			return false;
		}
		// 明细续行可省略父级字段，仅比较本行实际填写的父级值。
		for (int col = start; col < end; col++) {
			if (values[col] == null) {
				continue;
			}
			if (previous[col] == null) {
				return false;
			}
			java.lang.Object previousValue = previous[col].getValue();
			java.lang.Object value = values[col].getValue();
			// 数值相同但小数位数不同（如文本 10.00 和数值 10）仍属于同一父项。
			if (previousValue instanceof BigDecimal left && value instanceof BigDecimal right) {
				if (left.compareTo(right) != 0) {
					return false;
				}
			} else if (!Objects.equals(previousValue, value)) {
				return false;
			}
		}
		return true;
	}
}
