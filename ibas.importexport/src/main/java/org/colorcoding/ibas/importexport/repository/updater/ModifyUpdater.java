package org.colorcoding.ibas.importexport.repository.updater;

import java.util.Arrays;
import java.util.Objects;

import org.colorcoding.ibas.bobas.approval.IApprovalData;
import org.colorcoding.ibas.bobas.bo.IBODocument;
import org.colorcoding.ibas.bobas.bo.IBODocumentLine;
import org.colorcoding.ibas.bobas.bo.IBOLine;
import org.colorcoding.ibas.bobas.bo.IBOStorageTag;
import org.colorcoding.ibas.bobas.bo.IBOTagCanceled;
import org.colorcoding.ibas.bobas.bo.IBOTagDeleted;
import org.colorcoding.ibas.bobas.bo.IBOTagReferenced;
import org.colorcoding.ibas.bobas.bo.IBusinessObject;
import org.colorcoding.ibas.bobas.bo.IBusinessObjects;
import org.colorcoding.ibas.bobas.common.Numbers;
import org.colorcoding.ibas.bobas.core.fields.IFieldData;
import org.colorcoding.ibas.bobas.core.fields.IManagedFields;
import org.colorcoding.ibas.bobas.data.List;
import org.colorcoding.ibas.bobas.exception.BasRuntimeException;
import org.colorcoding.ibas.bobas.i18n.I18N;

public class ModifyUpdater extends DataUpdater {

	public ModifyUpdater() {
		this.setUniqueKeyMode(true);
	}

	// reset() 重置系统字段的值，但不清除导入时已产生的修改标记。
	private boolean isSystemField(IBusinessObject item, String name) {
		return switch (name) {
			case "ObjectCode", "LogInst", "CreateDate", "CreateTime", "CreateActionId", "CreateUserSign",
					"UpdateDate", "UpdateTime", "UpdateActionId", "UpdateUserSign" -> item instanceof IBOStorageTag;
			case "Referenced" -> item instanceof IBOTagReferenced;
			case "Deleted" -> item instanceof IBOTagDeleted;
			case "Canceled" -> item instanceof IBOTagCanceled;
			case "ApprovalStatus" -> item instanceof IApprovalData;
			case "Status" -> item instanceof IBODocument || item instanceof IBODocumentLine;
			case "LineStatus" -> item instanceof IBODocumentLine;
			default -> false;
		};
	}

	@Override
	public boolean isRequiredChilds(Object newData) {
		return true;
	}

	private IBusinessObject find(IBusinessObject item, List<IBusinessObject> candidates, IFieldData[] keys) {
		if (keys.length == 0) {
			return null;
		}
		return candidates.firstOrDefault(candidate -> {
			if (candidate == null || candidate.getClass() != item.getClass()) {
				return false;
			}
			for (IFieldData key : keys) {
				IFieldData field = ((IManagedFields) candidate).getField(key.getName());
				if (field == null || !Objects.equals(key.getValue(), field.getValue())) {
					return false;
				}
			}
			return true;
		});
	}

	private void checkParent(IBusinessObject line, IManagedFields parent) {
		for (IFieldData key : ((IManagedFields) line).getFields(IFieldData::isPrimaryKey)) {
			if (IBOLine.SECONDARY_PRIMARY_KEY_NAME.equals(key.getName())) {
				continue;
			}
			IFieldData field = parent.getField(key.getName());
			if (field != null && !Objects.equals(field.getValue(), key.getValue())) {
				throw new BasRuntimeException(I18N.prop("msg_ie_detail_conflict", line.getClass().getSimpleName()));
			}
		}
	}

	// 在同一父项下按行号定位，填写了完整唯一键时同时校验两者指向同一明细。
	private IBusinessObject findLine(IBOLine line, IManagedFields fields, List<IBusinessObject> candidates) {
		IBusinessObject byId = null;
		boolean hasId = Numbers.isPositive(line.getLineId());
		if (hasId) {
			byId = candidates.firstOrDefault(item -> item instanceof IBOLine old && old.getClass() == line.getClass()
					&& line.getLineId().equals(old.getLineId()));
		}
		IFieldData[] keys = fields.getFields(IFieldData::isUniqueKey);
		if (keys.length == 0 || !Arrays.stream(keys).allMatch(key -> key.isDirty() && key.getValue() != null
				&& !key.getValue().toString().isBlank())) {
			if (!hasId) {
				throw new BasRuntimeException(I18N.prop("msg_ie_detail_key", line.getClass().getSimpleName()));
			}
			return byId;
		}
		IBusinessObject byKey = find(line, candidates, keys);
		if (hasId && byKey != byId) {
			throw new BasRuntimeException(I18N.prop("msg_ie_detail_conflict", line.getClass().getSimpleName()));
		}
		return byKey;
	}

	@Override
	@SuppressWarnings("unchecked")
	public IBusinessObject apply(IBusinessObject newData, List<IBusinessObject> oldDatas) {
		if (oldDatas == null || !(newData instanceof IManagedFields newFields)) {
			return null;
		}
		IBusinessObject oldData;
		if (newData instanceof IBOLine line) {
			oldData = findLine(line, newFields, oldDatas);
		} else {
			IFieldData[] keys = this.isUniqueKeyMode() ? newFields.getFields(IFieldData::isUniqueKey)
					: newFields.getFields(IFieldData::isPrimaryKey);
			oldData = find(newData, oldDatas, keys);
		}
		if (!(oldData instanceof IManagedFields oldFields)) {
			return null;
		}
		// 同步主键和唯一键
		for (IFieldData item : oldFields.getFields(c -> c.isPrimaryKey() || c.isUniqueKey())) {
			IFieldData newField = newFields.getField(item.getName());
			if (newField == null) {
				continue;
			}
			newField.setValue(item.getValue());
		}
		// 同步修改过的值
		for (IFieldData item : newFields.getFields()) {
			if (item.isPrimaryKey()) {
				continue;
			}
			if (item.isUniqueKey()) {
				continue;
			}
			if (item.getValue() instanceof IBusinessObjects) {
				// 是数组，则子项比较
				IFieldData oldField = oldFields.getField(item.getName());
				if (oldField == null || !(oldField.getValue() instanceof IBusinessObjects)) {
					continue;
				}
				for (IBusinessObject newItem : ((IBusinessObjects<?, ?>) item.getValue())) {
					if (newItem instanceof IBOLine) {
						checkParent(newItem, oldFields);
					}
					if (this.apply(newItem, ((List<IBusinessObject>) oldField.getValue())) == null) {
						// 都没有匹配到，则添加
						((IBusinessObjects<IBusinessObject, ?>) oldField.getValue()).add(newItem);
					}
				}
			} else {
				if (!item.isDirty() || isSystemField(newData, item.getName())) {
					continue;
				}
				// 替换原值
				IFieldData oldField = oldFields.getField(item.getName());
				if (oldField != null) {
					oldField.setValue(item.getValue());
				}
			}
		}
		// 同步标记信息
		this.tagsOf(newData, oldData);
		// 返回找到的数据
		return oldData;
	}
}
