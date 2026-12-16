package org.colorcoding.ibas.importexport.transformer.template;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.colorcoding.ibas.bobas.bo.BOFactory;
import org.colorcoding.ibas.bobas.bo.BusinessObject;
import org.colorcoding.ibas.bobas.bo.IBOLine;
import org.colorcoding.ibas.bobas.bo.IBusinessObject;
import org.colorcoding.ibas.bobas.bo.IBusinessObjects;
import org.colorcoding.ibas.bobas.common.ICriteria;
import org.colorcoding.ibas.bobas.common.Strings;
import org.colorcoding.ibas.bobas.core.fields.IFieldData;
import org.colorcoding.ibas.bobas.core.fields.IManagedFields;
import org.colorcoding.ibas.bobas.i18n.I18N;
import org.colorcoding.ibas.importexport.MyConfiguration;

/**
 * 模板（sheet）
 * 
 * @author Niuren.Zhu
 *
 */
public class Template extends Area<Area<?>> {

	public static String TEMPLATE_NAME = String.format("%s@ibas", Template.class.getSimpleName());
	public static final String PROPERTY_PATH_SEPARATOR = ".";
	public static final String PROPERTY_PATH_LIST_SIGN = "[]";
	public static final String PROPERTY_PATH_FORMAT = "%s" + PROPERTY_PATH_SEPARATOR + "%s";
	public static final String LIST_PROPERTY_PATH_FORMAT = "%s" + PROPERTY_PATH_SEPARATOR + "%s"
			+ PROPERTY_PATH_LIST_SIGN;

	public Template() {
		this.setStartingRow(AREA_AUTO_REGION);
		this.setEndingRow(AREA_AUTO_REGION);
		this.setStartingColumn(AREA_AUTO_REGION);
		this.setEndingColumn(AREA_AUTO_REGION);
	}

	@FunctionalInterface
	public interface BatchHandler {
		void run() throws ResolvingException;
	}

	private int batchSize;
	private BatchHandler batchReady;
	private int rootCount;

	public final void setBatchHandler(int batchSize, BatchHandler batchReady) {
		this.batchSize = batchSize;
		this.batchReady = batchReady;
	}

	/** 遇到下一个主对象才结束上一批，防止截断最后一个对象的子项。 */
	void beforeRoot() throws ResolvingException {
		if (batchReady != null && rootCount >= batchSize) {
			batchReady.run();
			clearDatas();
			rootCount = 0;
		}
		rootCount++;
	}

	private boolean individualStatus;

	public final boolean isIndividualStatus() {
		return individualStatus;
	}

	public final void setIndividualStatus(boolean value) {
		this.individualStatus = value;
	}

	@Override
	public int getIndex() {
		return -1;
	}

	private Head head;

	/**
	 * 获取-模板头
	 * 
	 * @return
	 */
	public final Head getHead() {
		return head;
	}

	/**
	 * 设置-模板头
	 * 
	 * @param head
	 */
	final void setHead(Head head) {
		head.setParent(this);
		this.head = head;
	}

	private List<Object> objects;

	/**
	 * 获取-模板拥有对象
	 *
	 * @return
	 */
	public final Object[] getObjects() {
		if (this.objects == null) {
			this.objects = new ArrayList<>();
		}
		return this.objects.toArray(new Object[] {});
	}

	/**
	 * 添加-模板拥有对象
	 *
	 * @param object
	 */
	final void addObject(Object object) {
		if (this.objects == null) {
			this.objects = new ArrayList<>();
		}
		object.setParent(this);
		this.objects.add(object);
	}

	private Data datas;

	public final Data getDatas() {
		return datas;
	}

	/**
	 * 清理数据行，释放内存（保留模板结构）
	 */
	public final void clearDatas() {
		if (this.datas != null) {
			this.datas.clearRows();
		}
	}

	final void setDatas(Data datas) {
		datas.setParent(this);
		this.datas = datas;
	}

	@Override
	public String toString() {
		return String.format("{template: %s}", super.toString());
	}

	/**
	 * 解析对象，形成模板
	 * 
	 * 解析的对象isNew时，不处理IBOStorageTag相关属性，生成模板时应如此
	 * 
	 * @param bo 待解析对象
	 * @throws ResolvingException 无法识别异常
	 */
	public final void resolving(IBusinessObject bo) throws ResolvingException {
		if (bo == null) {
			// 无效数据
			return;
		}
		if (this.head == null) {
			// 未解析头
			this.resolvingHead(bo);
			this.resolvingObject(bo, this.getHead().getName(), null);
			// 填充模板信息
			this.setStartingColumn(this.getHead().getStartingColumn());
			this.setStartingRow(this.getHead().getStartingRow());
			if (this.getObjects().length > 0) {
				int maxEndingColumn = this.getStartingColumn();
				int maxEndingRow = this.getStartingRow();
				for (Object object : this.getObjects()) {
					if (object.getProperties().length > 0) {
						Property lastProperty = object.getProperties()[object.getProperties().length - 1];
						if (lastProperty.getEndingColumn() > maxEndingColumn) {
							maxEndingColumn = lastProperty.getEndingColumn();
						}
						if (lastProperty.getEndingRow() > maxEndingRow) {
							maxEndingRow = lastProperty.getEndingRow();
						}
					}
				}
				this.setEndingColumn(maxEndingColumn);
				this.setEndingRow(maxEndingRow);
				this.getHead().setEndingColumn(this.getEndingColumn());
			}
			this.setName(bo.getClass().getSimpleName());
			// 初始化数据区
			this.setDatas(new Data());
			int columnCount = 0;
			for (Object object : this.getObjects()) {
				columnCount += object.getProperties().length;
			}
			this.getDatas().setColumnCount(columnCount);
			this.getDatas().setStartingColumn(this.getStartingColumn());
			this.getDatas().setEndingColumn(this.getEndingColumn());
			this.getDatas().setStartingRow(this.getEndingRow() + 1);
		}
		if (this.getHead().getBindingClass() != bo.getClass()) {
			throw new ResolvingException("data class not match template binding.");
		}
		// 解析数据
		this.resolvingDatas(bo);
		this.setEndingRow(this.getDatas().getEndingRow());
	}

	/**
	 * 解析头区域
	 * 
	 * @param bo
	 * @throws ResolvingException
	 */
	private void resolvingHead(IBusinessObject bo) throws ResolvingException {
		Head head = new Head();
		head.setBindingClass(bo.getClass());
		head.setName(bo.getClass().getSimpleName());
		String boCode = BOFactory.codeOf(bo.getClass());
		if (boCode != null && !boCode.isEmpty()) {
			head.setCode(boCode);
		}
		this.setHead(head);
	}

	/**
	 * 解析对象区域
	 * 
	 * @param bo
	 * @return
	 * @throws ResolvingException
	 */
	private void resolvingObject(IBusinessObject bo, String name, String[] skips) throws ResolvingException {
		// 根对象
		Object object = new Object();
		object.setParent(this);
		object.setName(name);
		object.setStartingRow(Object.OBJECT_STARTING_ROW);
		object.setEndingRow(object.getStartingRow());
		object.setStartingColumn(
				this.getObjects().length > 0 ? this.getObjects()[this.getObjects().length - 1].getEndingColumn() + 1
						: Object.OBJECT_STARTING_COLUMN);
		object.resolving(bo, skips);
		object.setEndingColumn(object.getStartingColumn() + object.getProperties().length - 1);
		this.addObject(object);
		// 集合对象
		IManagedFields fields = (IManagedFields) bo;
		for (IFieldData field : fields.getFields()) {
			if (IBusinessObjects.class.isInstance(field.getValue())) {
				// 解析集合属性
				IBusinessObjects<?, ?> list = (IBusinessObjects<?, ?>) field.getValue();
				IBusinessObject subItem = list.firstOrDefault();
				if (subItem == null) {
					// 集合中没有对象，创建新的，并删除
					subItem = ((IBusinessObjects<?, ?>) field.getValue()).create();
					if (!bo.isNew()) {
						list.remove(subItem);// 非新建，移出自动添加对象
					}
				}
				if (subItem != null && !bo.getClass().isInstance(subItem)) {
					String[] sSkips = null;
					ICriteria criteria = list.getElementCriteria();
					if (criteria != null) {
						sSkips = new String[criteria.getConditions().size()];
						for (int i = 0; i < sSkips.length; i++) {
							sSkips[i] = criteria.getConditions().get(i).getAlias();
						}
					}
					// 非本身类型，不做处理，防止嵌套
					this.resolvingObject(subItem, String.format(LIST_PROPERTY_PATH_FORMAT, name, field.getName()),
							sSkips);
				}
			} else if (IBusinessObject.class.isInstance(field.getValue())
					&& !bo.getClass().isInstance(field.getValue())) {
				// 解析对象属性
				this.resolvingObject((IBusinessObject) field.getValue(),
						String.format(PROPERTY_PATH_FORMAT, name, field.getName()), null);
			}
		}
	}

	/**
	 * 解析数据区域
	 * 
	 * @param bo
	 * @throws ResolvingException
	 */
	private void resolvingDatas(IBusinessObject bo) throws ResolvingException {
		if (bo == null || this.head == null || this.objects == null) {
			// 未初始化，退出
			return;
		}
		this.resolvingDatas((IManagedFields) bo, this.getHead().getName());
	}

	private void resolvingDatas(IManagedFields boFields, String level) throws ResolvingException {
		if (boFields == null) {
			// 未初始化，退出
			return;
		}
		for (Object object : this.getObjects()) {
			if (!object.getName().startsWith(level)) {
				// 非此类，不做处理
				continue;
			}
			if (object.getName().equals(level)) {
				// 当前级别，同对象。如： TP - TP
				Cell[] row = this.getDatas().createRow();
				for (Property property : object.getProperties()) {
					Cell cell = new Cell();
					cell.setParent(property);
					cell.setStartingColumn(property.getStartingColumn());
					cell.setEndingColumn(cell.getStartingColumn());
					cell.setStartingRow(this.getDatas().getEndingRow());
					cell.setEndingRow(cell.getStartingRow());
					// 单元格赋值
					IFieldData field = boFields.getField(property.getName());
					if (field != null && field.getValue() != null) {
						cell.setValue(field.getValue());
					}
					if (property.getStartingColumn() >= 0 && property.getStartingColumn() < row.length) {
						row[property.getStartingColumn()] = cell;
					}
				}
			} else if (object.getName().indexOf(PROPERTY_PATH_SEPARATOR, level.length() + 1) < 0) {
				// 当前基本，不同对象。如：TP.BB - TP or TP.AA[] - TP
				if (object.getName().endsWith(PROPERTY_PATH_LIST_SIGN)) {
					// TP.AA[] - TP
					String property = object.getName().substring(level.length() + 1, object.getName().length() - 2);
					IFieldData field = boFields.getField(property);
					if (field != null && IBusinessObjects.class.isInstance(field.getValue())) {
						IBusinessObjects<?, ?> list = (IBusinessObjects<?, ?>) field.getValue();
						for (IBusinessObject item : list) {
							if (item instanceof IManagedFields) {
								// 处理此数据
								this.resolvingDatas((IManagedFields) item, object.getName());
							}
						}
					}
				} else {
					// TP.BB - TP
					String property = object.getName().substring(level.length() + 1);
					IFieldData field = boFields.getField(property);
					if (field != null && field.getValue() instanceof IManagedFields) {
						this.resolvingDatas((IManagedFields) field.getValue(), object.getName());
					}
				}
			}
		}
	}

	/** 按每行的对象路径定位父项，同一主对象的不同明细集合可以交替出现。 */
	public final IBusinessObject[] resolving() throws ResolvingException {
		if (this.head == null || this.objects == null || this.datas == null) {
			return new IBusinessObject[0];
		}
		Class<?> type = this.head.getBindingClass();
		if (!IBusinessObject.class.isAssignableFrom(type) || !IManagedFields.class.isAssignableFrom(type)) {
			throw new ResolvingException(I18N.prop("msg_ie_excel_object_path", this.head.getName()));
		}
		List<IBusinessObject> result = new ArrayList<>();
		Map<String, IManagedFields> parents = new HashMap<>();
		List<BusinessObject<?>> loading = new ArrayList<>();
		try {
			for (Cell[] row : this.datas.getRows()) {
				Object binding = null;
				for (Cell cell : row) {
					if (cell != null && cell.getValue() != null) {
						binding = cell.getParent().getParent();
						break;
					}
				}
				if (binding == null) {
					continue;
				}
				String path = binding.getName();
				IManagedFields fields;
				if (path.equals(this.head.getName())) {
					parents.clear();
					IBusinessObject bo = (IBusinessObject) type.getDeclaredConstructor().newInstance();
					fields = (IManagedFields) bo;
					result.add(bo);
				} else {
					fields = this.resolveChild(parents, path);
				}
				if (!binding.getBindingClass().isInstance(fields)) {
					throw new ResolvingException(I18N.prop("msg_ie_excel_object_path", path));
				}
				parents.put(path, fields);
				if (!this.isIndividualStatus() && fields instanceof BusinessObject<?> bo && !bo.isLoading()) {
					bo.setLoading(true);
					loading.add(bo);
				}
				this.applyRow(binding, fields, row);
			}
			return result.toArray(new IBusinessObject[0]);
		} catch (ResolvingException e) {
			throw e;
		} catch (Exception e) {
			throw new ResolvingException(e);
		} finally {
			for (BusinessObject<?> bo : loading) {
				bo.setLoading(false);
			}
		}
	}

	private IManagedFields resolveChild(Map<String, IManagedFields> parents, String path) throws ResolvingException {
		int split = path.lastIndexOf(PROPERTY_PATH_SEPARATOR);
		IManagedFields parent = split < 0 ? null : parents.get(path.substring(0, split));
		String name = path.substring(split + 1);
		boolean collection = name.endsWith(PROPERTY_PATH_LIST_SIGN);
		if (collection) {
			name = name.substring(0, name.length() - PROPERTY_PATH_LIST_SIGN.length());
		}
		IFieldData field = parent == null ? null : parent.getField(name);
		java.lang.Object value = field == null ? null : field.getValue();
		if (collection && value instanceof IBusinessObjects<?, ?> list) {
			value = list.create();
			if (this.isIndividualStatus() && value instanceof IBOLine line) {
				// 修改导入时，不能将新集合自动分配的行号当作原有明细的主键。
				line.setLineId(0);
			}
		}
		if (!(value instanceof IManagedFields)) {
			throw new ResolvingException(I18N.prop("msg_ie_excel_object_path", path));
		}
		return (IManagedFields) value;
	}

	private void applyRow(Object binding, IManagedFields fields, Cell[] row) throws ResolvingException {
		for (Property property : binding.getProperties()) {
			if (property == null) {
				continue;
			}
			Cell cell = row[property.getStartingColumn()];
			if (cell == null || cell.getValue() == null) {
				continue;
			}
			IFieldData field = fields.getField(property.getName());
			if (field == null) {
				throw new ResolvingException(I18N.prop("msg_ie_excel_unknown_field", cell.sourceAddress(),
						binding.getName(), property.getName()));
			}
			if (!field.getValueType().isInstance(cell.getValue())) {
				throw new ResolvingException(I18N.prop("msg_ie_excel_field_type", cell.sourceAddress(),
						field.getName(), field.getValueType().getSimpleName()));
			}
			field.setValue(cell.getValue());
		}
	}

	private FileWriter writer;

	public final FileWriter getWriter() {
		if (this.writer == null) {
			this.writer = new ExcelWriter();
		}
		return writer;
	}

	public final void setWriter(FileWriter writer) {
		this.writer = writer;
	}

	/**
	 * 模板内容输出文件
	 * 
	 * @param file
	 * @throws WriteFileException
	 * @throws IOException
	 */
	public final void write(File file) throws WriteFileException, IOException {
		this.getWriter().setTemplate(this);
		this.getWriter().write(file);
	}

	public static final String CONFIG_ITEM_TEMPLATE_EXCEL_READER = "TemplateExcelReader";

	private FileReader reader;

	protected final FileReader getReader() {
		if (this.reader == null) {
			String reader = MyConfiguration.getConfigValue(CONFIG_ITEM_TEMPLATE_EXCEL_READER);
			if (Strings.isNullOrEmpty(reader)) {
				this.reader = new ExcelReaderEx();
			} else {
				if (reader.indexOf(".") < 0) {
					reader = this.getClass().getName().replace(this.getClass().getSimpleName(), reader);
				}
				try {
					Class<?> clazz = Class.forName(reader);
					this.reader = (FileReader) clazz.getDeclaredConstructor().newInstance();
				} catch (Exception e) {
					throw new RuntimeException(e);
				}
			}
		}
		return reader;
	}

	protected final void setReader(FileReader reader) {
		this.reader = reader;
	}

	/**
	 * 解析文件，形成模板
	 * 
	 * @param file 待分析文件
	 * @throws ResolvingException 无法识别异常
	 */
	public final void resolving(File file) throws ResolvingException {
		if (this.head != null) {
			throw new ResolvingException("the template has been used.");
		}
		try {
			this.getReader().setTemplate(this);
			this.getReader().read(file);
		} catch (Exception e) {
			throw new ResolvingException(e);
		}
	}

}
