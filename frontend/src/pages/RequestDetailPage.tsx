import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { Link, useLocation, useNavigate, useParams } from "react-router-dom";
import {
  ArrowLeft,
  Calendar,
  Download,
  FileText,
  Hash,
  History,
  Image,
  Lock,
  MessageSquare,
  Plus,
  Save,
  Upload,
  User as UserIcon,
  UserPlus,
  Wrench,
} from "lucide-react";
import { Button } from "../shared/ui/Button";
import { Card, CardContent, CardHeader, CardTitle } from "../shared/ui/Card";
import { Modal } from "../shared/ui/Modal";
import { Select } from "../shared/ui/Select";
import { Skeleton } from "../shared/ui/Skeleton";
import { Textarea } from "../shared/ui/Textarea";
import { STATUS_CONFIG } from "../shared/lib/constants";
import {
  classifyApiError,
  extractApiError,
  formatAuditAction,
  formatDateTime,
  formatStatusLabel,
  sanitizeDownloadFilename,
} from "../shared/lib/utils";
import { commentsApi, filesApi, requestsApi, usersApi } from "../services/api";
import { useAuth } from "../features/auth/model/auth";
import type {
  Attachment,
  AuditLog,
  Comment,
  RequestDetail,
  Status,
  TechnicianOption,
} from "../shared/types";

type Tab = "overview" | "comments" | "history";

const STATUS_TRANSITIONS: Record<Status, Status[]> = {
  new: ["in_progress"],
  in_progress: ["paused", "done"],
  paused: ["in_progress"],
  done: [],
};

const ALLOWED_ATTACHMENT_TYPES = new Set([
  "image/jpeg",
  "image/png",
  "image/webp",
  "application/pdf",
]);
const MAX_ATTACHMENT_SIZE = 10 * 1024 * 1024;

function buildAttachmentDownloadUrl(requestId: string, attachmentId: string): string {
  return `/requests/${encodeURIComponent(requestId)}/attachments/${encodeURIComponent(attachmentId)}/download`;
}

function formatFileSize(bytes: number): string {
  if (bytes < 1024) return `${bytes} Б`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} КБ`;
  return `${(bytes / (1024 * 1024)).toFixed(1)} МБ`;
}

function triggerBlobDownload(blob: Blob, fileName: string) {
  const objectUrl = URL.createObjectURL(blob);
  const link = document.createElement("a");
  link.href = objectUrl;
  link.download = fileName;
  document.body.appendChild(link);
  link.click();
  document.body.removeChild(link);
  window.setTimeout(() => URL.revokeObjectURL(objectUrl), 1000);
}

function AttachmentCard({ attachment, requestId }: { attachment: Attachment; requestId: string }) {
  const isImage = attachment.file_type.startsWith("image/");
  const [previewUrl, setPreviewUrl] = useState<string | null>(null);
  const [loadingPreview, setLoadingPreview] = useState(isImage);
  const [downloading, setDownloading] = useState(false);
  const [downloadError, setDownloadError] = useState("");
  const downloadUrl = buildAttachmentDownloadUrl(requestId, attachment.id);

  useEffect(() => {
    if (!isImage) return;
    const controller = new AbortController();
    let objectUrl: string | null = null;
    setLoadingPreview(true);
    setDownloadError("");

    filesApi
      .download(downloadUrl, controller.signal)
      .then((blob) => {
        if (controller.signal.aborted) return;
        objectUrl = URL.createObjectURL(blob);
        setPreviewUrl(objectUrl);
      })
      .catch((error) => {
        if (controller.signal.aborted) return;
        setDownloadError(extractApiError(error, "Не удалось загрузить файл"));
      })
      .finally(() => {
        if (!controller.signal.aborted) {
          setLoadingPreview(false);
        }
      });

    return () => {
      controller.abort();
      if (objectUrl) {
        URL.revokeObjectURL(objectUrl);
      }
    };
  }, [attachment.id, downloadUrl, isImage]);

  const handleDownload = async () => {
    setDownloading(true);
    setDownloadError("");
    try {
      const blob = await filesApi.download(downloadUrl);
      const safeFileName = sanitizeDownloadFilename(attachment.file_name, attachment.file_type);
      triggerBlobDownload(blob, safeFileName);
    } catch (error) {
      setDownloadError(extractApiError(error, "Не удалось скачать файл"));
    } finally {
      setDownloading(false);
    }
  };

  if (isImage) {
    return (
      <div className="group flex flex-col overflow-hidden rounded-lg border border-neutral-200 bg-white">
        <div className="relative aspect-video bg-neutral-100">
          {loadingPreview ? (
            <div className="skeleton h-full w-full" />
          ) : previewUrl ? (
            <img
              src={previewUrl}
              alt={attachment.file_name}
              className="h-full w-full object-cover"
            />
          ) : (
            <div className="flex h-full w-full items-center justify-center px-2 text-center text-xs text-red-600">
              {downloadError || "Не удалось загрузить изображение"}
            </div>
          )}
        </div>
        <div className="flex items-center justify-between gap-2 px-2.5 py-2 text-xs">
          <span className="truncate text-neutral-700" title={attachment.file_name}>
            {attachment.file_name}
          </span>
          <button
            type="button"
            onClick={() => void handleDownload()}
            disabled={downloading}
            aria-label={`Скачать ${attachment.file_name}`}
            className="shrink-0 rounded p-1 text-neutral-500 hover:bg-neutral-100 hover:text-neutral-900 disabled:opacity-50"
          >
            <Download className="h-3.5 w-3.5" />
          </button>
        </div>
      </div>
    );
  }

  return (
    <div className="flex flex-col justify-between gap-2 rounded-lg border border-neutral-200 bg-neutral-50 p-3">
      <div className="flex items-start gap-2.5">
        <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-lg bg-red-50 text-red-600">
          <FileText className="h-5 w-5" />
        </div>
        <div className="min-w-0 flex-1">
          <p className="truncate text-xs font-medium text-neutral-900" title={attachment.file_name}>
            {attachment.file_name}
          </p>
          <p className="mt-0.5 text-[11px] text-neutral-500">
            {attachment.file_type === "application/pdf" ? "PDF" : attachment.file_type} ·{" "}
            {formatFileSize(attachment.file_size)}
          </p>
        </div>
      </div>
      {downloadError && <p className="text-[11px] text-red-600">{downloadError}</p>}
      <Button
        type="button"
        size="sm"
        variant="secondary"
        loading={downloading}
        onClick={() => void handleDownload()}
        className="w-full justify-center"
      >
        <Download className="h-3.5 w-3.5" />
        Скачать
      </Button>
    </div>
  );
}

export default function RequestDetailPage() {
  const { id = "" } = useParams();
  const location = useLocation();
  const navigate = useNavigate();
  const { user } = useAuth();
  const fileInputRef = useRef<HTMLInputElement>(null);

  const [request, setRequest] = useState<RequestDetail | null>(null);
  const [comments, setComments] = useState<Comment[]>([]);
  const [auditLog, setAuditLog] = useState<AuditLog[]>([]);
  const [attachments, setAttachments] = useState<Attachment[]>([]);
  const [technicians, setTechnicians] = useState<TechnicianOption[]>([]);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState("");
  const [activeTab, setActiveTab] = useState<Tab>("overview");
  const [commentText, setCommentText] = useState("");
  const [isInternalComment, setIsInternalComment] = useState(false);
  const [commentLoading, setCommentLoading] = useState(false);
  const [commentError, setCommentError] = useState("");
  const [statusModal, setStatusModal] = useState(false);
  const [newStatus, setNewStatus] = useState<Status | "">("");
  const [statusComment, setStatusComment] = useState("");
  const [statusLoading, setStatusLoading] = useState(false);
  const [statusError, setStatusError] = useState("");
  const [assignModal, setAssignModal] = useState(false);
  const [selectedTech, setSelectedTech] = useState("");
  const [assignLoading, setAssignLoading] = useState(false);
  const [assignError, setAssignError] = useState("");
  const [internalNotes, setInternalNotes] = useState("");
  const [notesSaving, setNotesSaving] = useState(false);
  const [notesError, setNotesError] = useState("");
  const [notesConflict, setNotesConflict] = useState(false);
  const [notesSaved, setNotesSaved] = useState(false);
  const [uploadingFile, setUploadingFile] = useState(false);
  const [uploadError, setUploadError] = useState("");
  const routePrefix = location.pathname.split("/")[1] || user?.role || "client";
  const isStaff = user?.role === "manager" || user?.role === "technician";
  const isManager = user?.role === "manager";

  const loadData = useCallback(
    async (options: { silent?: boolean } = {}) => {
      if (!options.silent) {
        setLoading(true);
      }
      setLoadError("");

      try {
        const requestData = await requestsApi.getById(id);
        setRequest(requestData);
        setComments(requestData.comments ?? []);
        setAuditLog(requestData.audit_logs ?? []);
        setAttachments(requestData.attachments ?? []);
        setInternalNotes(requestData.internal_notes ?? "");
        setNotesConflict(false);
      } catch (error: unknown) {
        if (!options.silent) {
          setRequest(null);
          setComments([]);
          setAuditLog([]);
          setAttachments([]);
        }
        setLoadError(extractApiError(error, "Не удалось загрузить заявку"));
      } finally {
        if (!options.silent) {
          setLoading(false);
        }
      }
    },
    [id]
  );

  useEffect(() => {
    void loadData();
  }, [loadData]);

  useEffect(() => {
    if (!isManager) return;
    let cancelled = false;
    usersApi
      .getTechnicians()
      .then((techs) => {
        if (!cancelled) {
          setTechnicians(techs);
        }
      })
      .catch(() => {
        // Ignore technician list load failure
      });
    return () => {
      cancelled = true;
    };
  }, [isManager]);

  useEffect(() => {
    if (!isStaff && activeTab === "history") {
      setActiveTab("overview");
    }
  }, [activeTab, isStaff]);

  const availableTransitions = useMemo(
    () => (request ? STATUS_TRANSITIONS[request.status] : []),
    [request]
  );

  const tabs = useMemo(() => {
    const baseTabs: Array<{ key: Tab; label: string; icon: typeof Wrench }> = [
      { key: "overview", label: "Обзор", icon: Wrench },
      { key: "comments", label: `Комментарии (${comments.length})`, icon: MessageSquare },
    ];
    if (isStaff) {
      baseTabs.push({ key: "history", label: "История", icon: History });
    }
    return baseTabs;
  }, [comments.length, isStaff]);

  const closeStatusModal = () => {
    setStatusModal(false);
    setNewStatus("");
    setStatusComment("");
    setStatusError("");
  };

  const openAssignModal = () => {
    setSelectedTech(request?.assigned_to || "");
    setAssignError("");
    setAssignModal(true);
  };

  const closeAssignModal = () => {
    setAssignModal(false);
    setSelectedTech("");
    setAssignError("");
  };

  const handleSubmitComment = async (event: React.FormEvent) => {
    event.preventDefault();
    if (!commentText.trim() || request?.status === "done") return;

    setCommentError("");
    setCommentLoading(true);
    try {
      const comment = await commentsApi.create(id, {
        body: commentText.trim(),
        is_internal: isStaff ? isInternalComment : false,
      });
      setComments((prev) => [...prev, comment]);
      setCommentText("");
      setIsInternalComment(false);
    } catch (error) {
      setCommentError(extractApiError(error, "Не удалось отправить комментарий"));
    } finally {
      setCommentLoading(false);
    }
  };

  const handleStatusChange = async () => {
    if (!newStatus || !request) return;
    if (newStatus === "paused" && !statusComment.trim()) {
      setStatusError("Укажите причину приостановки заявки");
      return;
    }

    setStatusError("");
    setStatusLoading(true);
    try {
      const updated = await requestsApi.updateStatus(id, {
        status: newStatus,
        comment: statusComment.trim() || undefined,
        version: request.version,
      });
      setRequest((prev) => (prev ? { ...prev, ...updated } : updated));
      closeStatusModal();
      await loadData({ silent: true });
    } catch (error) {
      const classified = classifyApiError(error, "Не удалось обновить статус заявки");
      setStatusError(classified.message);
      if (classified.status === 409) {
        void loadData({ silent: true });
      }
    } finally {
      setStatusLoading(false);
    }
  };

  const handleAssignTechnician = async () => {
    if (!selectedTech || !request) return;
    setAssignError("");
    setAssignLoading(true);
    try {
      const updated = await requestsApi.assign(id, selectedTech, request.version);
      setRequest((prev) => (prev ? { ...prev, ...updated } : updated));
      closeAssignModal();
      await loadData({ silent: true });
    } catch (error) {
      const classified = classifyApiError(error, "Не удалось назначить техника");
      setAssignError(classified.message);
      if (classified.status === 409) {
        void loadData({ silent: true });
      }
    } finally {
      setAssignLoading(false);
    }
  };

  const handleSaveInternalNotes = async () => {
    if (!isStaff || !request || request.status === "done") return;
    setNotesError("");
    setNotesConflict(false);
    setNotesSaved(false);
    setNotesSaving(true);
    try {
      const updated = await requestsApi.update(id, {
        internal_notes: internalNotes,
        version: request.version,
      });
      setRequest((prev) => (prev ? { ...prev, ...updated } : updated));
      setInternalNotes(updated.internal_notes ?? "");
      setNotesSaved(true);
    } catch (error) {
      const classified = classifyApiError(error, "Не удалось сохранить внутренние заметки");
      setNotesError(classified.message);
      if (classified.status === 409) {
        setNotesConflict(true);
      }
    } finally {
      setNotesSaving(false);
    }
  };

  const handleUploadAttachment = async (event: React.ChangeEvent<HTMLInputElement>) => {
    const selectedFiles = Array.from(event.target.files || []);
    event.target.value = "";
    if (selectedFiles.length === 0 || request?.status === "done") return;

    setUploadError("");
    setUploadingFile(true);
    const errors: string[] = [];

    try {
      for (const file of selectedFiles) {
        if (!ALLOWED_ATTACHMENT_TYPES.has(file.type)) {
          errors.push(`${file.name}: неподдерживаемый формат`);
          continue;
        }
        if (file.size > MAX_ATTACHMENT_SIZE) {
          errors.push(`${file.name}: размер превышает 10 МБ`);
          continue;
        }
        try {
          const uploaded = await filesApi.upload(id, file);
          setAttachments((prev) => [...prev, uploaded]);
        } catch (error) {
          errors.push(`${file.name}: ${extractApiError(error, "ошибка загрузки")}`);
        }
      }
      if (errors.length > 0) {
        setUploadError(errors.join("; "));
      }
    } finally {
      setUploadingFile(false);
    }
  };

  if (loading) {
    return (
      <div className="mx-auto max-w-4xl space-y-6">
        <Skeleton className="h-8 w-48" />
        <Skeleton className="h-64 w-full rounded-xl" />
      </div>
    );
  }

  if (!request) {
    return (
      <div className="mx-auto max-w-4xl">
        <p className="text-lg text-neutral-500">{loadError || "Заявка не найдена"}</p>
        <Button
          variant="secondary"
          className="mt-4"
          onClick={() => navigate(`/${routePrefix}/requests`)}
        >
          Назад к списку
        </Button>
      </div>
    );
  }

  const currentStatusConfig = STATUS_CONFIG[request.status];
  const isDone = request.status === "done";
  const pauseMissingComment = newStatus === "paused" && !statusComment.trim();

  return (
    <div className="mx-auto max-w-4xl space-y-6">
      <div className="flex flex-wrap items-start justify-between gap-4">
        <div className="flex items-center gap-3">
          <Link
            to={`/${routePrefix}/requests`}
            className="rounded-lg p-2 -ml-2 text-neutral-500 transition-colors hover:bg-neutral-100 hover:text-neutral-900"
          >
            <ArrowLeft className="h-5 w-5" />
          </Link>
          <div>
            <h1 className="text-2xl font-bold tracking-tight text-neutral-900">
              {request.machine_name}
            </h1>
            <p className="mt-0.5 text-sm text-neutral-500">
              {request.machine_type}
              {request.serial_number && ` · ${request.serial_number}`}
            </p>
          </div>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          {isManager && !isDone && (
            <Button variant="secondary" onClick={openAssignModal}>
              <UserPlus className="h-4 w-4" />
              {request.assigned_to ? "Сменить техника" : "Назначить техника"}
            </Button>
          )}
          {isStaff && availableTransitions.length > 0 && (
            <Button onClick={() => setStatusModal(true)}>Обновить статус</Button>
          )}
        </div>
      </div>

      <div
        className="flex items-center gap-4 rounded-xl border p-4"
        style={{
          backgroundColor: currentStatusConfig.bg,
          borderColor: `${currentStatusConfig.color}30`,
        }}
      >
        <div
          className="h-3 w-3 shrink-0 rounded-full"
          style={{ backgroundColor: currentStatusConfig.color }}
        />
        <div className="flex-1">
          <p className="text-sm font-semibold" style={{ color: currentStatusConfig.color }}>
            {currentStatusConfig.label}
          </p>
          <p className="mt-0.5 text-xs text-neutral-600">
            Обновлено {formatDateTime(request.updated_at)}
          </p>
        </div>
        {request.assigned_technician_name && (
          <div className="flex items-center gap-1.5 text-xs text-neutral-600">
            <UserIcon className="h-3.5 w-3.5" />
            {request.assigned_technician_name}
          </div>
        )}
      </div>

      <div className="border-b border-neutral-200">
        <nav className="flex gap-6">
          {tabs.map((tab) => (
            <button
              key={tab.key}
              type="button"
              onClick={() => setActiveTab(tab.key)}
              className={`flex items-center gap-2 border-b-2 pb-3 text-sm font-medium transition-colors ${
                activeTab === tab.key
                  ? "border-neutral-900 text-neutral-900"
                  : "border-transparent text-neutral-500 hover:text-neutral-700"
              }`}
            >
              <tab.icon className="h-4 w-4" />
              {tab.label}
            </button>
          ))}
        </nav>
      </div>

      {activeTab === "overview" && (
        <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
          <Card>
            <CardHeader>
              <CardTitle className="text-sm">Информация</CardTitle>
            </CardHeader>
            <CardContent className="space-y-3 text-sm">
              <div className="flex items-start gap-2">
                <Wrench className="mt-0.5 h-4 w-4 shrink-0 text-neutral-400" />
                <div>
                  <p className="text-xs text-neutral-500">Станок</p>
                  <p className="font-medium text-neutral-900">{request.machine_name}</p>
                </div>
              </div>
              <div className="flex items-start gap-2">
                <Hash className="mt-0.5 h-4 w-4 shrink-0 text-neutral-400" />
                <div>
                  <p className="text-xs text-neutral-500">Тип</p>
                  <p className="font-medium text-neutral-900">{request.machine_type}</p>
                </div>
              </div>
              {request.serial_number && (
                <div className="flex items-start gap-2">
                  <Hash className="mt-0.5 h-4 w-4 shrink-0 text-neutral-400" />
                  <div>
                    <p className="text-xs text-neutral-500">Серийный номер</p>
                    <p className="font-medium text-neutral-900">{request.serial_number}</p>
                  </div>
                </div>
              )}
              <div className="flex items-start gap-2">
                <UserIcon className="mt-0.5 h-4 w-4 shrink-0 text-neutral-400" />
                <div>
                  <p className="text-xs text-neutral-500">Контактное лицо</p>
                  <p className="font-medium text-neutral-900">{request.contact_person}</p>
                </div>
              </div>
              <div className="flex items-start gap-2">
                <Calendar className="mt-0.5 h-4 w-4 shrink-0 text-neutral-400" />
                <div>
                  <p className="text-xs text-neutral-500">Дата создания</p>
                  <p className="font-medium text-neutral-900">
                    {formatDateTime(request.created_at)}
                  </p>
                </div>
              </div>
            </CardContent>
          </Card>

          <Card>
            <CardHeader>
              <CardTitle className="text-sm">Описание проблемы</CardTitle>
            </CardHeader>
            <CardContent>
              <p className="whitespace-pre-wrap text-sm leading-relaxed text-neutral-700">
                {request.description}
              </p>
            </CardContent>
          </Card>

          {request.assigned_technician_name && (
            <Card>
              <CardHeader>
                <CardTitle className="text-sm">Назначенный техник</CardTitle>
              </CardHeader>
              <CardContent>
                <div className="flex items-center gap-3">
                  <div className="flex h-10 w-10 items-center justify-center rounded-full bg-neutral-100 font-medium text-neutral-600">
                    {request.assigned_technician_name.charAt(0)}
                  </div>
                  <div>
                    <p className="font-medium text-neutral-900">
                      {request.assigned_technician_name}
                    </p>
                    <p className="text-xs text-neutral-500">Техник</p>
                  </div>
                </div>
              </CardContent>
            </Card>
          )}

          {isStaff && (
            <Card>
              <CardHeader>
                <CardTitle className="flex items-center gap-2 text-sm">
                  <Lock className="h-4 w-4 text-amber-600" />
                  Внутренние заметки
                </CardTitle>
              </CardHeader>
              <CardContent className="space-y-3">
                {isDone ? (
                  <>
                    <p className="whitespace-pre-wrap text-sm leading-relaxed text-neutral-700">
                      {request.internal_notes || "Заметок нет"}
                    </p>
                    <p className="text-xs text-neutral-500">
                      Заявка завершена — редактирование заметок недоступно.
                    </p>
                  </>
                ) : (
                  <>
                    <Textarea
                      placeholder="Служебные заметки для менеджеров и техников..."
                      value={internalNotes}
                      onChange={(event) => {
                        setInternalNotes(event.target.value);
                        setNotesSaved(false);
                      }}
                      rows={3}
                    />
                    {notesError && (
                      <div
                        role="alert"
                        className="flex flex-col sm:flex-row sm:items-center justify-between gap-2 rounded-lg border border-red-200 bg-red-50 px-3 py-2 text-xs text-red-700"
                      >
                        <span>{notesError}</span>
                        {notesConflict && (
                          <Button
                            type="button"
                            size="sm"
                            variant="secondary"
                            onClick={() => void loadData({ silent: true })}
                          >
                            Обновить данные
                          </Button>
                        )}
                      </div>
                    )}
                    <div className="flex items-center justify-between gap-2">
                      <span className="text-xs text-emerald-700">
                        {notesSaved ? "Заметки сохранены" : ""}
                      </span>
                      <Button
                        type="button"
                        size="sm"
                        loading={notesSaving}
                        onClick={() => void handleSaveInternalNotes()}
                      >
                        <Save className="h-3.5 w-3.5" />
                        Сохранить
                      </Button>
                    </div>
                  </>
                )}
              </CardContent>
            </Card>
          )}

          <Card className="md:col-span-2">
            <CardHeader className="flex flex-row items-center justify-between gap-2">
              <CardTitle className="flex items-center gap-2 text-sm">
                <Image className="h-4 w-4" />
                Файлы ({attachments.length})
              </CardTitle>
              {isDone ? (
                <span className="text-xs text-neutral-500">
                  Заявка завершена — загрузка файлов отключена
                </span>
              ) : (
                <div>
                  <input
                    ref={fileInputRef}
                    type="file"
                    multiple
                    accept="image/jpeg,image/png,image/webp,application/pdf"
                    onChange={(event) => void handleUploadAttachment(event)}
                    className="hidden"
                  />
                  <Button
                    type="button"
                    size="sm"
                    variant="secondary"
                    loading={uploadingFile}
                    onClick={() => fileInputRef.current?.click()}
                  >
                    <Upload className="h-3.5 w-3.5" />
                    Загрузить файл
                  </Button>
                </div>
              )}
            </CardHeader>
            <CardContent className="space-y-3">
              {uploadError && (
                <div
                  role="alert"
                  className="rounded-lg border border-red-200 bg-red-50 px-3 py-2 text-xs text-red-700"
                >
                  {uploadError}
                </div>
              )}
              {attachments.length === 0 ? (
                <div className="flex h-24 items-center justify-center text-sm text-neutral-400">
                  Файлы не прикреплены
                </div>
              ) : (
                <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 md:grid-cols-3">
                  {attachments.map((attachment) => (
                    <AttachmentCard
                      key={attachment.id}
                      attachment={attachment}
                      requestId={request.id}
                    />
                  ))}
                </div>
              )}
            </CardContent>
          </Card>
        </div>
      )}

      {activeTab === "comments" && (
        <div className="space-y-4">
          {isDone ? (
            <Card>
              <CardContent className="pt-5">
                <p className="text-sm text-neutral-500">
                  Заявка завершена — добавление новых комментариев недоступно.
                </p>
              </CardContent>
            </Card>
          ) : (
            <Card>
              <CardContent className="pt-5">
                <form onSubmit={handleSubmitComment} className="space-y-3">
                  <Textarea
                    placeholder="Напишите комментарий..."
                    value={commentText}
                    onChange={(event) => setCommentText(event.target.value)}
                    rows={3}
                  />
                  {commentError && (
                    <div
                      role="alert"
                      className="rounded-lg border border-red-200 bg-red-50 px-3 py-2 text-sm text-red-700"
                    >
                      {commentError}
                    </div>
                  )}
                  <div className="flex flex-wrap items-center justify-between gap-3">
                    {isStaff ? (
                      <label className="inline-flex items-center gap-2 text-xs text-neutral-600 cursor-pointer select-none">
                        <input
                          type="checkbox"
                          checked={isInternalComment}
                          onChange={(event) => setIsInternalComment(event.target.checked)}
                          className="h-4 w-4 rounded border-neutral-300 text-neutral-900 focus:ring-neutral-900"
                        />
                        <Lock className="h-3.5 w-3.5 text-amber-600" />
                        Внутренний комментарий (скрыт от клиента)
                      </label>
                    ) : (
                      <div />
                    )}
                    <Button type="submit" loading={commentLoading} disabled={!commentText.trim()}>
                      <Plus className="h-4 w-4" />
                      Отправить
                    </Button>
                  </div>
                </form>
              </CardContent>
            </Card>
          )}

          {comments.length === 0 ? (
            <Card>
              <CardContent className="pt-8 text-center text-sm text-neutral-400">
                Комментариев пока нет
              </CardContent>
            </Card>
          ) : (
            comments.map((comment) => (
              <Card
                key={comment.id}
                className={comment.is_internal ? "border-amber-200 bg-amber-50/40" : undefined}
              >
                <CardContent className="pt-5">
                  <div className="flex items-start gap-3">
                    <div
                      className="flex h-9 w-9 shrink-0 items-center justify-center rounded-full text-sm font-medium text-white"
                      style={{
                        backgroundColor:
                          comment.author.role === "manager"
                            ? "#8b5cf6"
                            : comment.author.role === "technician"
                              ? "#10b981"
                              : "#3b82f6",
                      }}
                    >
                      {comment.author.full_name.charAt(0)}
                    </div>
                    <div className="min-w-0 flex-1">
                      <div className="mb-1 flex flex-wrap items-center gap-2">
                        <span className="text-sm font-medium text-neutral-900">
                          {comment.author.full_name}
                        </span>
                        {comment.is_internal && (
                          <span className="inline-flex items-center gap-1 rounded-full bg-amber-100 px-2 py-0.5 text-[11px] font-medium text-amber-800">
                            <Lock className="h-3 w-3" />
                            Внутренний
                          </span>
                        )}
                        <span className="text-xs text-neutral-400">
                          {formatDateTime(comment.created_at)}
                        </span>
                      </div>
                      <p className="whitespace-pre-wrap text-sm leading-relaxed text-neutral-700">
                        {comment.body}
                      </p>
                    </div>
                  </div>
                </CardContent>
              </Card>
            ))
          )}
        </div>
      )}

      {isStaff && activeTab === "history" && (
        <Card>
          <CardContent className="pt-5">
            {auditLog.length === 0 ? (
              <p className="py-8 text-center text-sm text-neutral-400">История изменений пуста</p>
            ) : (
              <div className="space-y-0">
                {auditLog.map((log, index) => (
                  <div key={log.id} className="flex gap-4">
                    <div className="flex flex-col items-center">
                      <div className="h-2.5 w-2.5 shrink-0 rounded-full bg-neutral-300" />
                      {index < auditLog.length - 1 && (
                        <div className="mt-1 w-px flex-1 bg-neutral-200" />
                      )}
                    </div>
                    <div className="min-w-0 flex-1 pb-6">
                      <p className="text-sm text-neutral-900">
                        <span className="font-medium">{log.actor.full_name}</span>{" "}
                        <span className="text-neutral-500">{formatAuditAction(log.action)}</span>
                      </p>
                      {(log.old_status || log.new_status) && (
                        <p className="mt-1 text-xs font-medium text-neutral-700">
                          {log.old_status ? `${formatStatusLabel(log.old_status)} → ` : ""}
                          {formatStatusLabel(log.new_status)}
                        </p>
                      )}
                      {log.comment && (
                        <p className="mt-1 rounded-lg bg-neutral-50 px-3 py-2 text-xs text-neutral-500">
                          {log.comment}
                        </p>
                      )}
                      <p className="mt-1 text-xs text-neutral-400">
                        {formatDateTime(log.created_at)}
                      </p>
                    </div>
                  </div>
                ))}
              </div>
            )}
          </CardContent>
        </Card>
      )}

      <Modal open={statusModal} onClose={closeStatusModal} title="Обновить статус" size="sm">
        <div className="space-y-4">
          <div>
            <label className="mb-1.5 block text-sm font-medium text-neutral-700">
              Новый статус
            </label>
            <div className="grid grid-cols-2 gap-2">
              {availableTransitions.map((status) => (
                <button
                  key={status}
                  type="button"
                  onClick={() => {
                    setNewStatus(status);
                    setStatusError("");
                  }}
                  className={`rounded-lg border p-3 text-left transition-all ${
                    newStatus === status
                      ? "bg-neutral-50 ring-1 ring-neutral-900 border-neutral-900"
                      : "border-neutral-200 hover:border-neutral-300"
                  }`}
                >
                  <div className="flex items-center gap-2">
                    <div
                      className="h-2.5 w-2.5 rounded-full"
                      style={{ backgroundColor: STATUS_CONFIG[status].color }}
                    />
                    <span className="text-sm font-medium text-neutral-900">
                      {STATUS_CONFIG[status].label}
                    </span>
                  </div>
                </button>
              ))}
            </div>
          </div>

          {newStatus === "paused" && (
            <Textarea
              label="Комментарий (обязательно)"
              placeholder="Укажите причину остановки..."
              value={statusComment}
              onChange={(event) => {
                setStatusComment(event.target.value);
                if (statusError) setStatusError("");
              }}
              rows={3}
            />
          )}

          {statusError && (
            <div
              role="alert"
              className="rounded-lg border border-red-200 bg-red-50 px-3 py-2 text-sm text-red-700"
            >
              {statusError}
            </div>
          )}

          <div className="flex justify-end gap-3 pt-2">
            <Button variant="secondary" onClick={closeStatusModal}>
              Отмена
            </Button>
            <Button
              onClick={() => void handleStatusChange()}
              loading={statusLoading}
              disabled={!newStatus || pauseMissingComment}
            >
              Подтвердить
            </Button>
          </div>
        </div>
      </Modal>

      <Modal open={assignModal} onClose={closeAssignModal} title="Назначить техника" size="sm">
        <div className="space-y-4">
          {assignError && (
            <div
              role="alert"
              className="rounded-lg border border-red-200 bg-red-50 px-3 py-2 text-sm text-red-700"
            >
              {assignError}
            </div>
          )}

          <Select
            label="Техник"
            placeholder="Выберите техника..."
            options={technicians.map((tech) => ({
              value: tech.id,
              label: tech.full_name,
            }))}
            value={selectedTech}
            onChange={(event) => setSelectedTech(event.target.value)}
          />

          <div className="flex justify-end gap-3 pt-2">
            <Button variant="secondary" onClick={closeAssignModal}>
              Отмена
            </Button>
            <Button
              onClick={() => void handleAssignTechnician()}
              loading={assignLoading}
              disabled={!selectedTech}
            >
              Назначить
            </Button>
          </div>
        </div>
      </Modal>
    </div>
  );
}
