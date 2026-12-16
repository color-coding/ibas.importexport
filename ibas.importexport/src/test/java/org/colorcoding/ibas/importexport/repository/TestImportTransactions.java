package org.colorcoding.ibas.importexport.repository;

import java.util.ArrayList;
import java.util.List;

import org.colorcoding.ibas.bobas.bo.IBusinessObject;
import org.colorcoding.ibas.bobas.common.ICriteria;
import org.colorcoding.ibas.bobas.common.OperationResult;
import org.colorcoding.ibas.bobas.file.FileItem;
import org.colorcoding.ibas.bobas.i18n.I18N;
import org.colorcoding.ibas.bobas.organization.OrganizationFactory;
import org.colorcoding.ibas.bobas.repository.ITransaction;
import org.colorcoding.ibas.bobas.repository.RepositoryException;
import org.colorcoding.ibas.importexport.bo.exporttemplate.ExportTemplate;
import org.colorcoding.ibas.importexport.data.emDataUpdateMethod;
import org.colorcoding.ibas.importexport.transformer.FileTransformer;
import org.colorcoding.ibas.importexport.transformer.TransformerFactory;
import org.colorcoding.ibas.importexport.transformer.TransformerInfo;

import junit.framework.TestCase;

/** 通过仓库的事务接口模拟失败，不连接数据库或写入业务表。 */
public class TestImportTransactions extends TestCase {
	private static class TestTransaction implements ITransaction {
		final List<String> events = new ArrayList<>();
		boolean active;
		boolean failCommit;
		boolean committedBeforeFailure;
		boolean failRollback;

		@Override
		public String getId() {
			return "test";
		}

		@Override
		public boolean inTransaction() {
			return active;
		}

		@Override
		public boolean beginTransaction() {
			events.add("begin");
			active = true;
			return true;
		}

		@Override
		public void commit() throws RepositoryException {
			events.add("commit");
			if (failCommit) {
				active = !committedBeforeFailure;
				failCommit = false;
				throw new RepositoryException("commit failed");
			}
			active = false;
		}

		@Override
		public void rollback() throws RepositoryException {
			events.add("rollback");
			if (failRollback) {
				throw new RepositoryException("rollback failed");
			}
			active = false;
		}

		@Override
		public <T> T[] fetch(Class<?> type, ICriteria criteria) {
			throw new AssertionError("Unexpected database fetch");
		}

		@Override
		public <T> T[] save(T[] items) {
			throw new AssertionError("Unexpected database save");
		}

		@Override
		public void close() {
		}
	}

	private final TestTransaction transaction = new TestTransaction();
	private final BORepositoryImportExport repository = new BORepositoryImportExport() {
		@Override
		protected <T extends IBusinessObject> OperationResult<T> save(T item) {
			transaction.events.add("save");
			if ("bad".equals(((ExportTemplate) item).getName())) {
				return new OperationResult<>(new Exception("save failed"));
			}
			if ("invalid-id".equals(((ExportTemplate) item).getName())) {
				return new OperationResult<T>().addResultObjects(new ExportTemplate() {
					private static final long serialVersionUID = 1L;

					@Override
					public String toString() {
						throw new IllegalStateException("invalid identifier");
					}
				});
			}
			return new OperationResult<T>().addResultObjects(item);
		}

		@Override
		protected <T extends IBusinessObject> OperationResult<T> fetch(Class<?> type, ICriteria criteria) {
			transaction.events.add("fetch");
			return new OperationResult<>(new Exception("fetch failed"));
		}
	};

	@TransformerInfo(name = "FILE_TESTIMPORT_TO")
	public static class TestInput extends FileTransformer {
		@Override
		public void transform() {
			List<IBusinessObject> items = new ArrayList<>();
			for (String name : getInputData().get(0).getName().split(",")) {
				ExportTemplate item = new ExportTemplate();
				item.setName(name);
				item.setObjectKey(items.size() + 1);
				items.add(item);
			}
			setOutputData(items);
		}
	}

	private OperationResult<String> runImport(emDataUpdateMethod method, String... names) throws Exception {
		repository.setTransaction(transaction);
		FileItem file = new FileItem();
		file.setName("input.testimport");
		file.setPath(String.join(",", names));
		TransformerInfo info = TestInput.class.getAnnotation(TransformerInfo.class);
		TransformerFactory.create().getTransformers().put(info, TestInput.class);
		try {
			OperationResult<String> result = repository.importData(file, method, OrganizationFactory.SYSTEM_USER.getToken());
			if (result.getError() != null) {
				throw result.getError();
			}
			return result;
		} finally {
			TransformerFactory.create().getTransformers().remove(info);
		}
	}

	public void testTR_T10_SaveFailureContinuesWithNextItem() throws Exception {
		OperationResult<String> result = runImport(emDataUpdateMethod.SKIP, "one", "bad", "three");
		assertEquals(List.of("begin", "save", "commit", "begin", "save", "rollback", "begin", "save", "commit"),
				transaction.events);
		assertEquals(2, result.getResultObjects().size());
		assertTrue(result.getInformations().stream().anyMatch(info -> "IMPORT_ERROR".equals(info.getName())
				&& info.getContent().contains("[2]") && info.getContent().contains("save failed")));
		assertTrue(result.getInformations().stream().anyMatch(info -> "SAVE_DATA_COUNT".equals(info.getName())
				&& "2".equals(info.getContent())));
	}

	public void testTR_T11_IdentifierFailureRollsBackBeforeCommit() throws Exception {
		OperationResult<String> result = runImport(emDataUpdateMethod.SKIP, "invalid-id");
		assertEquals(List.of("begin", "save", "rollback"), transaction.events);
		assertTrue(result.getResultObjects().isEmpty());
		assertTrue(result.getInformations().stream().anyMatch(info -> "IMPORT_ERROR".equals(info.getName())
				&& info.getContent().contains("invalid identifier")));
	}

	private void assertCommitFailure() throws Exception {
		transaction.failCommit = true;
		try {
			runImport(emDataUpdateMethod.SKIP, "one", "two");
			fail("An uncertain commit must stop the import.");
		} catch (Exception e) {
			assertEquals(I18N.prop("msg_ie_commit_unknown", 1), e.getMessage());
			assertEquals("commit failed", e.getCause().getMessage());
			if (transaction.failRollback) {
				assertEquals("rollback failed", e.getCause().getSuppressed()[0].getMessage());
			}
		}
	}

	public void testTR_T12_CommitFailureStopsImport() throws Exception {
		assertCommitFailure();
		assertEquals(List.of("begin", "save", "commit", "rollback"), transaction.events);
	}

	public void testTR_T13_LateCommitFailureStopsImport() throws Exception {
		transaction.committedBeforeFailure = true;
		assertCommitFailure();
		assertEquals(List.of("begin", "save", "commit"), transaction.events);
	}

	public void testTR_T14_CommitAndRollbackFailure() throws Exception {
		transaction.failRollback = true;
		assertCommitFailure();
		assertEquals(List.of("begin", "save", "commit", "rollback"), transaction.events);
	}

	public void testTR_T15_RollbackFailureStopsImport() throws Exception {
		transaction.failRollback = true;
		try {
			runImport(emDataUpdateMethod.SKIP, "bad", "two");
			fail("Rollback failure must stop the import.");
		} catch (Exception e) {
			assertEquals("save failed", e.getCause().getMessage());
			assertEquals("rollback failed", e.getCause().getSuppressed()[0].getMessage());
		}
		assertEquals(List.of("begin", "save", "rollback"), transaction.events);
	}

	public void testTR_T16_OuterTransactionRemainsWithCaller() throws Exception {
		transaction.active = true;
		try {
			runImport(emDataUpdateMethod.SKIP, "one", "bad", "three");
			fail("The caller must see the error.");
		} catch (Exception e) {
			assertEquals("save failed", e.getCause().getMessage());
		}
		assertEquals(List.of("save", "save"), transaction.events);
		assertTrue(transaction.active);
	}

	public void testTR_T17_FetchFailureDoesNotSave() throws Exception {
		OperationResult<String> result = runImport(emDataUpdateMethod.MODIFY, "one");
		assertEquals(List.of("begin", "fetch", "rollback"), transaction.events);
		assertTrue(result.getResultObjects().isEmpty());
	}
}
