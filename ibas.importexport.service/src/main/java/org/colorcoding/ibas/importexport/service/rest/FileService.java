package org.colorcoding.ibas.importexport.service.rest;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.List;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import org.colorcoding.ibas.bobas.bo.IBusinessObject;
import org.colorcoding.ibas.bobas.common.IOperationResult;
import org.colorcoding.ibas.bobas.common.OperationResult;
import org.colorcoding.ibas.bobas.common.Strings;
import org.colorcoding.ibas.bobas.data.emYesNo;
import org.colorcoding.ibas.bobas.file.FileItem;
import org.colorcoding.ibas.bobas.i18n.I18N;
import org.colorcoding.ibas.bobas.logic.common.IBOApprovalContract;
import org.colorcoding.ibas.bobas.message.Logger;
import org.colorcoding.ibas.bobas.message.MessageLevel;
import org.colorcoding.ibas.bobas.repository.jersey.FileRepositoryService;
import org.colorcoding.ibas.bobas.serialization.ISerializer;
import org.colorcoding.ibas.bobas.serialization.SerializationFactory;
import org.colorcoding.ibas.importexport.MyConfiguration;
import org.colorcoding.ibas.importexport.data.DataConvert;
import org.colorcoding.ibas.importexport.data.DataExportInfo;
import org.colorcoding.ibas.importexport.data.DataWrapping;
import org.colorcoding.ibas.importexport.data.emDataUpdateMethod;
import org.colorcoding.ibas.importexport.transformer.FileTransformer;
import org.colorcoding.ibas.importexport.transformer.IFileTransformer;
import org.colorcoding.ibas.importexport.transformer.TransformerFactory;
import org.glassfish.jersey.media.multipart.FormDataBodyPart;
import org.glassfish.jersey.media.multipart.FormDataMultiPart;

@Path("file")
public class FileService extends FileRepositoryService {

	public FileService() {
		super("$$");
		this.setGroupingFiles(false);
		this.setRepositoryFolder(MyConfiguration.getTempFolder());
	}

	private class BORepositoryImportExport
			extends org.colorcoding.ibas.importexport.repository.BORepositoryImportExport {
		/**
		 * 跳过审批流
		 * 
		 * @param value
		 */
		public final void setSkipApprovalProcess(boolean value) {
			if (value == true) {
				this.addSkipLogics(IBOApprovalContract.class);
			} else {
				super.setSkipLogics(false);
			}
		}

	}

	@POST
	@Path("upload")
	@Consumes(MediaType.MULTIPART_FORM_DATA)
	@Produces(MediaType.APPLICATION_JSON)
	public OperationResult<FileItem> upload(FormDataMultiPart formData,
			@HeaderParam("authorization") String authorization, @QueryParam("token") String token) {
		return super.save(formData.getField("file"), MyConfiguration.optToken(authorization, token));
	}

	@POST
	@Path("import")
	@Consumes(MediaType.MULTIPART_FORM_DATA)
	@Produces(MediaType.APPLICATION_JSON)
	public OperationResult<String> importData(FormDataMultiPart formData,
			@HeaderParam("authorization") String authorization, @QueryParam("token") String token) {
		try {
			// 处理请求参数
			token = MyConfiguration.optToken(authorization, token);
			OperationResult<FileItem> opRsltFile = null;
			emDataUpdateMethod updateMethod = emDataUpdateMethod.SKIP;
			emYesNo skipApproval = emYesNo.NO;
			emYesNo singleTransaction = emYesNo.YES;
			for (List<FormDataBodyPart> bodyParts : formData.getFields().values()) {
				for (FormDataBodyPart bodyPart : bodyParts) {
					if ("file".equalsIgnoreCase(bodyPart.getName())) {
						opRsltFile = super.save(bodyPart, token);
						if (opRsltFile.getError() != null) {
							throw opRsltFile.getError();
						}
					} else if ("updateMethod".equalsIgnoreCase(bodyPart.getName())) {
						String value = bodyPart.getValue();
						if (!Strings.isNullOrEmpty(value)) {
							updateMethod = DataConvert.convert(emDataUpdateMethod.class, value.toUpperCase());
						}
					} else if ("skipApproval".equalsIgnoreCase(bodyPart.getName())) {
						String value = bodyPart.getValue();
						if (!Strings.isNullOrEmpty(value)) {
							skipApproval = DataConvert.convert(emYesNo.class, value.toUpperCase());
						}
					} else if ("singleTransaction".equalsIgnoreCase(bodyPart.getName())) {
						String value = bodyPart.getValue();
						if (!Strings.isNullOrEmpty(value)) {
							singleTransaction = DataConvert.convert(emYesNo.class, value.toUpperCase());
						}
					}
				}
			}
			if (opRsltFile == null || opRsltFile.getResultObjects().isEmpty()) {
				throw new Exception(I18N.prop("msg_ie_invalid_data"));
			}
			// 导入文件
			OperationResult<String> operationResult = new OperationResult<String>();
			try (BORepositoryImportExport boRepository = new BORepositoryImportExport()) {
				boRepository.setUserToken(token);
				if (skipApproval == emYesNo.YES) {
					boRepository.setSkipApprovalProcess(true);
				}
				boolean myTrans = singleTransaction == emYesNo.YES && boRepository.beginTransaction();
				boolean committing = false;
				try {
					for (FileItem data : opRsltFile.getResultObjects()) {
						IOperationResult<String> imported = boRepository.importData(data, updateMethod);
						if (imported.getError() != null) {
							throw imported.getError();
						}
						operationResult.addResultObjects(imported.getResultObjects());
						operationResult.addInformations(imported.getInformations());
					}
					if (myTrans) {
						committing = true;
						boRepository.commitTransaction();
					}
				} catch (Exception e) {
					if (myTrans) {
						try {
							boRepository.rollbackTransaction();
						} catch (Exception rollbackError) {
							e.addSuppressed(rollbackError);
						}
					}
					if (committing) {
						throw new Exception(I18N.prop("msg_ie_batch_commit_unknown"), e);
					}
					throw e;
				}
			}
			return operationResult;
		} catch (Exception e) {
			return new OperationResult<String>(e);
		}
	}

	@POST
	@Path("parse")
	@Consumes(MediaType.MULTIPART_FORM_DATA)
	@Produces(MediaType.APPLICATION_JSON)
	public OperationResult<DataWrapping> parseData(FormDataMultiPart formData,
			@HeaderParam("authorization") String authorization, @QueryParam("token") String token) {
		try {
			// 保存文件
			OperationResult<FileItem> opRsltFile = super.save(formData.getField("file"),
					MyConfiguration.optToken(authorization, token));
			if (opRsltFile.getError() != null) {
				throw opRsltFile.getError();
			}
			// 解析文件
			IFileTransformer transformer;
			OperationResult<DataWrapping> operationResult = new OperationResult<DataWrapping>();
			ISerializer serializer = SerializationFactory.createManager().create(SerializationFactory.TYPE_JSON);

			for (FileItem data : opRsltFile.getResultObjects()) {
				try {
					if (data == null || data.getName().indexOf(".") < 0) {
						throw new Exception(I18N.prop("msg_bobas_invalid_data"));
					}
					// 创建转换者
					String type = data.getName().substring(data.getName().lastIndexOf(".") + 1);
					if (type != null && type.equalsIgnoreCase("xlsm")) {
						// 带宏的excel文件，识别为普通问
						type = "xlsx";
					}
					type = String.format(FileTransformer.GROUP_TEMPLATE, type).toUpperCase();
					transformer = TransformerFactory.create().create(type);
					Logger.log(MessageLevel.DEBUG, BORepositoryImportExport.MSG_TRANSFORMER_IMPORT_DATA,
							transformer.getClass().getName());
					// 转换文件数据到业务对象
					transformer.addInputData(new File(data.getPath()));
					transformer.transform();
					for (IBusinessObject object : transformer.getOutputData()) {
						ByteArrayOutputStream writer = new ByteArrayOutputStream();
						serializer.serialize(object, writer);
						operationResult.addResultObjects(new DataWrapping(writer.toString()));
					}
				} catch (Exception e) {
					Logger.log(e);
					throw e;
				}
			}
			return operationResult;
		} catch (Exception e) {
			return new OperationResult<DataWrapping>(e);
		}
	}

	protected String nameElement(String name) {
		int index = 0;
		for (char item : name.toCharArray()) {
			if (Character.isUpperCase(item)) {
				index++;
			} else {
				break;
			}
		}
		if (index > 0) {
			if (index == 1 || index == name.length()) {
				name = name.substring(0, index).toLowerCase() + name.substring(index);
			} else {
				index -= 1;
				name = name.substring(0, index).toLowerCase() + name.substring(index);
			}
		}
		return name;
	}

	@POST
	@Path("export")
	@Consumes(MediaType.MULTIPART_FORM_DATA)
	@Produces(MediaType.APPLICATION_OCTET_STREAM)
	public void exportData(FormDataMultiPart formData, @Context HttpServletResponse response,
			@HeaderParam("authorization") String authorization, @QueryParam("token") String token) {
		try {
			// 获取导出的文件
			ISerializer serializer = SerializationFactory.createManager().create("json");
			DataExportInfo info = new DataExportInfo();
			for (Method method : DataExportInfo.class.getMethods()) {
				if (method.getParameterCount() != 1) {
					continue;
				}
				String name = method.getName();
				if (name.startsWith("set")) {
					name = name.substring(3);
				} else {
					continue;
				}
				name = this.nameElement(name);
				FormDataBodyPart bodyPart = formData.getField(name);
				if (bodyPart == null) {
					continue;
				}
				Class<?> clazz = method.getParameterTypes()[0];
				Object value = null;
				if (clazz == String.class) {
					value = bodyPart.getValueAs(String.class);
				} else if (clazz == InputStream.class) {
					value = bodyPart.getValueAs(InputStream.class);
				} else {
					value = serializer.deserialize(bodyPart.getValueAs(InputStream.class), clazz);
				}
				try {
					method.invoke(info, value);
				} catch (Exception e) {
					Logger.log(e);
				}
			}
			token = MyConfiguration.optToken(authorization, token);
			try (BORepositoryImportExport boRepository = new BORepositoryImportExport()) {
				boRepository.setUserToken(token);
				IOperationResult<FileItem> opRsltExport = boRepository.exportData(info);
				if (opRsltExport.getError() != null) {
					throw new WebApplicationException(
							Response.status(500).type(MediaType.APPLICATION_JSON).entity(opRsltExport).build());
				}
				FileItem fileItem = opRsltExport.getResultObjects().firstOrDefault();
				if (fileItem != null) {
					// 数据存在，尝试转为字节数组
					// 为文件命名
					response.setHeader("Content-Disposition",
							String.format("attachment;filename=%s", fileItem.getName()));
					// 设置内容类型
					if (info.getContentType() != null && !info.getContentType().isEmpty()) {
						response.setContentType(info.getContentType());
					} else {
						response.setContentType(MediaType.APPLICATION_OCTET_STREAM);
					}
					fileItem.writeTo(response.getOutputStream());
					response.getOutputStream().flush();
				} else {
					// 无效的导出数据
					throw new WebApplicationException(500);
				}
			}
		} catch (WebApplicationException e) {
			throw e;
		} catch (Exception e) {
			throw new WebApplicationException(e);
		}
	}
}
