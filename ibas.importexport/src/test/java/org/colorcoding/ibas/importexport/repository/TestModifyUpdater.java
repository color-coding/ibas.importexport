package org.colorcoding.ibas.importexport.repository;

import static org.junit.Assert.assertThrows;

import org.colorcoding.ibas.bobas.bo.BusinessObject;
import org.colorcoding.ibas.bobas.bo.IBOLine;
import org.colorcoding.ibas.bobas.bo.IBusinessObject;
import org.colorcoding.ibas.bobas.core.IPropertyInfo;
import org.colorcoding.ibas.bobas.data.ArrayList;
import org.colorcoding.ibas.bobas.db.DataType;
import org.colorcoding.ibas.bobas.db.DbField;
import org.colorcoding.ibas.bobas.exception.BasRuntimeException;
import org.colorcoding.ibas.bobas.i18n.I18N;
import org.colorcoding.ibas.importexport.repository.updater.ModifyUpdater;

import junit.framework.TestCase;

public class TestModifyUpdater extends TestCase {
	/** 未实现 IBOTagDeleted 的明细，Deleted 为普通业务字段。 */
	public static class Detail extends BusinessObject<Detail> implements IBOLine {
		private static final long serialVersionUID = 1L;

		@DbField(name = "LineId", type = DataType.NUMERIC, primaryKey = true)
		public static final IPropertyInfo<Integer> PROPERTY_LINEID = registerProperty("LineId", Integer.class, Detail.class);

		@DbField(name = "Number", type = DataType.ALPHANUMERIC, uniqueKey = true)
		public static final IPropertyInfo<String> PROPERTY_NUMBER = registerProperty("Number", String.class, Detail.class);

		@DbField(name = "Deleted", type = DataType.ALPHANUMERIC)
		public static final IPropertyInfo<String> PROPERTY_DELETED = registerProperty("Deleted", String.class, Detail.class);

		@Override
		public Integer getLineId() {
			return getProperty(PROPERTY_LINEID);
		}

		@Override
		public void setLineId(Integer value) {
			setProperty(PROPERTY_LINEID, value);
		}
	}

	private final ModifyUpdater updater = new ModifyUpdater();
	private final ArrayList<IBusinessObject> existing = new ArrayList<>();
	private final Detail input = new Detail();

	@Override
	protected void setUp() {
		updater.setUniqueKeyMode(false);
		for (String number : new String[] { "A", "B" }) {
			Detail detail = new Detail();
			detail.setLineId(existing.size() + 1);
			detail.setProperty(Detail.PROPERTY_NUMBER, number);
			detail.setProperty(Detail.PROPERTY_DELETED, "old");
			existing.add(detail);
		}
		input.setProperty(Detail.PROPERTY_NUMBER, "B");
		input.setProperty(Detail.PROPERTY_DELETED, "new");
	}

	public void testTR_T20_UniqueKeyWithoutLineIdAllowsCustomField() {
		assertSame(existing.get(1), updater.apply(input, existing));
		assertEquals("old", ((Detail) existing.get(0)).getProperty(Detail.PROPERTY_DELETED));
		assertEquals("new", ((Detail) existing.get(1)).getProperty(Detail.PROPERTY_DELETED));
	}

	public void testTR_T21_ConflictingExplicitKeys() {
		assertTrue(input.getField("Number").isUniqueKey());
		input.setLineId(1);
		BasRuntimeException error = assertThrows(BasRuntimeException.class, () -> updater.apply(input, existing));
		assertEquals(I18N.prop("msg_ie_detail_conflict", "Detail"), error.getMessage());
	}

	public void testTR_T22_UnmatchedUniqueKeyLeavesLineIdForTargetCollection() {
		input.setProperty(Detail.PROPERTY_NUMBER, "C");
		assertNull(updater.apply(input, existing));
		assertEquals(Integer.valueOf(0), input.getLineId());
	}
}
