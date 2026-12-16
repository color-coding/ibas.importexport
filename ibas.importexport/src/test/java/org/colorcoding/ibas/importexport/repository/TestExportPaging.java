package org.colorcoding.ibas.importexport.repository;

import java.io.File;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;

import org.colorcoding.ibas.bobas.bo.BOFactory;
import org.colorcoding.ibas.bobas.bo.BOUtilities;
import org.colorcoding.ibas.bobas.bo.IBusinessObject;
import org.colorcoding.ibas.bobas.common.Condition;
import org.colorcoding.ibas.bobas.common.ConditionOperation;
import org.colorcoding.ibas.bobas.common.Criteria;
import org.colorcoding.ibas.bobas.common.ICriteria;
import org.colorcoding.ibas.bobas.common.OperationResult;
import org.colorcoding.ibas.bobas.common.Sort;
import org.colorcoding.ibas.bobas.common.SortType;
import org.colorcoding.ibas.bobas.db.DbAdapter;
import org.colorcoding.ibas.bobas.organization.OrganizationFactory;
import org.colorcoding.ibas.importexport.MyConfiguration;
import org.colorcoding.ibas.importexport.bo.exporttemplate.ExportTemplateItem;
import org.colorcoding.ibas.importexport.data.DataExportInfo;
import org.colorcoding.ibas.importexport.transformer.TransformerFactory;
import org.colorcoding.ibas.importexport.transformer.TransformerFile;
import org.colorcoding.ibas.importexport.transformer.TransformerInfo;
import org.colorcoding.ibas.initialfantasy.bo.organization.User;

import junit.framework.TestCase;

public class TestExportPaging extends TestCase {
	private final DbAdapter adapter = new DbAdapter() {
		@Override
		public Connection createConnection(String server, String dbName, String userName, String userPwd) {
			throw new AssertionError("Unexpected database connection");
		}
	};

	private final List<ICriteria> queries = new ArrayList<>();
	private static final List<Integer> exported = new ArrayList<>();
	private static final List<Integer> batches = new ArrayList<>();

	@TransformerInfo(name = "TEST_EXPORT_PAGING")
	public static class TestOutput extends TransformerFile {
		@Override
		public void transform() {
			batches.add(getInputData().size());
			for (IBusinessObject item : getInputData()) {
				exported.add(item instanceof User user ? user.getDocEntry() : ((ExportTemplateItem) item).getLineId());
			}
			getInputData().clear();
			setOutputData(List.of(new File("test-output")));
		}
	}

	/** 按数据库排序后的顺序提供数据，交给框架执行筛选和分页。 */
	private void assertExport(Criteria criteria, IBusinessObject... rows) {
		Class<?> type = rows[0].getClass();
		BORepositoryImportExport repository = new BORepositoryImportExport() {
			@Override
			protected <T extends IBusinessObject> OperationResult<T> fetch(Class<?> boType, ICriteria query) {
				assertEquals(type, boType);
				queries.add(query);
				assertTrue(queries.size() <= 2);
				return new OperationResult<T>().addResultObjects(BOUtilities.fetch(List.of(rows), query));
			}
		};
		exported.clear();
		batches.clear();
		String key = MyConfiguration.CONFIG_ITEM_DB_STATEMENT_BATCH_COUNT;
		String previous = MyConfiguration.getConfigValue(key, "");
		TransformerInfo info = TestOutput.class.getAnnotation(TransformerInfo.class);
		TransformerFactory.create().getTransformers().put(info, TestOutput.class);
		MyConfiguration.create().addConfigValue(key, "2");
		try {
			if (type == ExportTemplateItem.class) {
				BOFactory.register("TEST_DETAIL", type);
				criteria.setBusinessObject("TEST_DETAIL");
				criteria.getConditions().add(new Condition("ItemID", ConditionOperation.EQUAL, "A"));
			} else {
				BOFactory.register(type);
				criteria.setBusinessObject(BOFactory.codeOf(type));
				criteria.getConditions().add(new Condition("DocEntry", ConditionOperation.GREATER_THAN, 0));
			}
			DataExportInfo request = new DataExportInfo();
			request.setTransformer(info.name());
			request.setCriteria(criteria);
			assertNull(repository.exportData(request, OrganizationFactory.SYSTEM_USER.getToken()).getError());
			assertEquals(List.of(2, 1), batches);
			assertEquals(1, criteria.getConditions().size());
		} finally {
			if (type == ExportTemplateItem.class) {
				BOFactory.unregister("TEST_DETAIL", type);
			}
			MyConfiguration.create().addConfigValue(key, previous);
			TransformerFactory.create().getTransformers().remove(info);
		}
	}

	private User user(int id) {
		User user = new User();
		user.setDocEntry(id);
		user.setCode(List.of("B", "C", "A").get(id - 1));
		user.setName(List.of("Z", "X", "Y").get(id - 1));
		return user;
	}

	private ExportTemplateItem line(int id, String item) {
		ExportTemplateItem line = new ExportTemplateItem();
		line.setObjectKey(42);
		line.setLineId(id);
		line.setItemID(item);
		return line;
	}

	public void testTR_T01_DefaultMasterPaging() throws Exception {
		Criteria criteria = new Criteria();
		assertExport(criteria, user(1), user(2), user(3));
		assertEquals(List.of(1, 2, 3), exported);
		assertEquals(2, queries.size());
		assertTrue(queries.get(0).getSorts().isEmpty());
		assertEquals("DocEntry", adapter.convert(queries.get(0), User.class).getSorts().get(0).getAlias());
		assertEquals("DocEntry", queries.get(1).getConditions().get(1).getAlias());
		assertTrue(criteria.getSorts().isEmpty());
	}

	public void testTR_T02_MasterCodePaging() {
		Criteria criteria = new Criteria();
		criteria.getSorts().add(new Sort("Code", SortType.ASCENDING));
		assertExport(criteria, user(3), user(1), user(2));
		assertEquals(List.of(3, 1, 2), exported);
		assertEquals(2, queries.size());
		assertEquals(2, queries.get(0).getResultCount());
		assertEquals("Code", queries.get(1).getConditions().get(1).getAlias());
		assertEquals("B", queries.get(1).getConditions().get(1).getValue());
	}

	public void testTR_T03_NonKeySortKeepsOrderAcrossBatches() {
		Criteria criteria = new Criteria();
		criteria.getSorts().add(new Sort("Name", SortType.ASCENDING));
		assertExport(criteria, user(2), user(3), user(1));
		assertEquals(List.of(2, 3, 1), exported);
		assertEquals(1, queries.size());
		assertEquals("Name", queries.get(0).getSorts().get(0).getAlias());
	}

	public void testTR_T04_CompoundKeysKeepFilterAndSortDirection() {
		Criteria criteria = new Criteria();
		criteria.getSorts().add(new Sort("ObjectKey", SortType.ASCENDING));
		criteria.getSorts().add(new Sort("LineId", SortType.DESCENDING));
		assertExport(criteria, line(4, "A"), line(3, "A"), line(2, "B"), line(1, "A"));
		assertEquals(List.of(4, 3, 1), exported);
		assertEquals(2, queries.size());
		assertEquals(SortType.DESCENDING, queries.get(1).getSorts().get(1).getSortType());
	}

	public void testTR_T05_DefaultDetailPaging() throws Exception {
		assertExport(new Criteria(), line(1, "A"), line(2, "A"), line(3, "B"), line(4, "A"));
		assertEquals(List.of(1, 2, 4), exported);
		assertEquals(2, queries.size());
		assertTrue(queries.get(0).getSorts().isEmpty());
		ICriteria query = adapter.convert(queries.get(0), ExportTemplateItem.class);
		assertEquals(2, query.getResultCount());
		assertEquals(2, query.getSorts().size());
		assertEquals("ObjectKey", query.getSorts().get(0).getAlias());
		assertEquals("LineId", query.getSorts().get(1).getAlias());
	}

	public void testTR_T06_PartialKeyPaging() {
		Criteria criteria = new Criteria();
		criteria.getSorts().add(new Sort("ObjectKey", SortType.DESCENDING));
		assertExport(criteria, line(1, "A"), line(2, "A"), line(3, "B"), line(4, "A"));
		assertEquals(List.of(1, 2, 4), exported);
		assertEquals(2, queries.size());
		assertEquals(1, criteria.getSorts().size());
		assertEquals(1, queries.get(0).getSorts().size());
		for (ICriteria query : queries) {
			ICriteria converted = adapter.convert(query, ExportTemplateItem.class);
			assertEquals("\"ObjectKey\" DESC, \"LineId\" ASC", adapter.parsingOrder(converted.getSorts()));
		}
	}
}
