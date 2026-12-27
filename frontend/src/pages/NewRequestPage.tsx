import { useRef, useState } from "react";
import { ArrowLeft, CheckCircle2, FileText, Image, Upload, X } from "lucide-react";
import { Link, useNavigate } from "react-router-dom";
import { Button } from "../shared/ui/Button";
import { Card, CardContent } from "../shared/ui/Card";
import { Input } from "../shared/ui/Input";
import { Select } from "../shared/ui/Select";
import { Textarea } from "../shared/ui/Textarea";
import { filesApi, requestsApi } from "../services/api";
import { useAuth } from "../features/auth/model/auth";
import { classifyApiError, cn } from "../shared/lib/utils";

const MACHINE_TYPES = [
  "Токарный станок",
  "Фрезерный станок",
  "Шлифовальный станок",
  "Сверлильный станок",
  "Станок ЧПУ",
  "Зубообрабатывающий",
  "Пресс",
  "Другое",
];

const ALLOWED_MIME_TYPES = new Set(["image/jpeg", "image/png", "image/webp", "application/pdf"]);
const MAX_FILE_SIZE_BYTES = 10 * 1024 * 1024;
const MAX_FILES = 10;

function generateIdempotencyKey(): string {
  return typeof crypto !== "undefined" && typeof crypto.randomUUID === "function"
    ? crypto.randomUUID()
    : `${Date.now()}-${Math.random().toString(36).slice(2)}`;
}

interface PendingFile {
  key: string;
  file: File;
  uploaded: boolean;
}

export default function NewRequestPage() {
  const navigate = useNavigate();
  const { user } = useAuth();
  const [loading, setLoading] = useState(false);
  const [form, setForm] = useState({
    machine_name: "",
    machine_type: "",
    serial_number: "",
    description: "",
    contact_person: "",
  });
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [submitError, setSubmitError] = useState<{ message: string; kind: string } | null>(null);
  const [fileError, setFileError] = useState("");
  const [isDragging, setIsDragging] = useState(false);
  const [files, setFiles] = useState<PendingFile[]>([]);
  const [createdRequestId, setCreatedRequestId] = useState<string | null>(null);
  const createdRequestIdRef = useRef<string | null>(null);
  const idempotencyKeyRef = useRef<string>(generateIdempotencyKey());
  const lastSubmittedPayloadRef = useRef<string | null>(null);

  const isRetryUploadMode = createdRequestId !== null;
  const disabledFieldClass =
    "disabled:bg-neutral-100 disabled:text-neutral-500 disabled:cursor-not-allowed";

  const update = (field: string, value: string) => {
    if (createdRequestIdRef.current !== null) return;
    setForm((prev) => ({ ...prev, [field]: value }));
    if (errors[field]) setErrors((prev) => ({ ...prev, [field]: "" }));
  };

  const processSelectedFiles = (selected: File[]) => {
    setFileError("");
    const rejected: string[] = [];
    const valid: PendingFile[] = [];

    for (const file of selected) {
      if (!ALLOWED_MIME_TYPES.has(file.type)) {
        rejected.push(`${file.name} (неподдерживаемый формат)`);
        continue;
      }
      if (file.size > MAX_FILE_SIZE_BYTES) {
        rejected.push(`${file.name} (больше 10 МБ)`);
        continue;
      }
      valid.push({
        key: `${file.name}-${file.size}-${file.lastModified}-${Math.random().toString(36).slice(2, 7)}`,
        file,
        uploaded: false,
      });
    }

    const remainingSlots = Math.max(0, MAX_FILES - files.length);
    if (valid.length > remainingSlots) {
      rejected.push(`превышен лимит в ${MAX_FILES} файлов`);
    }
    const accepted = valid.slice(0, remainingSlots);
    if (accepted.length > 0) {
      setFiles((prev) => [...prev, ...accepted].slice(0, MAX_FILES));
    }

    if (rejected.length > 0) {
      setFileError(
        `Отклонено: ${rejected.join(", ")}. Допустимы JPEG, PNG, WEBP, PDF до 10 МБ (максимум ${MAX_FILES} файлов).`
      );
    }
  };

  const handleFiles = (event: React.ChangeEvent<HTMLInputElement>) => {
    const selected = Array.from(event.target.files || []);
    if (selected.length > 0) {
      processSelectedFiles(selected);
    }
    event.target.value = "";
  };

  const handleDragOver = (event: React.DragEvent<HTMLLabelElement>) => {
    event.preventDefault();
    event.stopPropagation();
    if (!isDragging) setIsDragging(true);
  };

  const handleDragLeave = (event: React.DragEvent<HTMLLabelElement>) => {
    event.preventDefault();
    event.stopPropagation();
    setIsDragging(false);
  };

  const handleDrop = (event: React.DragEvent<HTMLLabelElement>) => {
    event.preventDefault();
    event.stopPropagation();
    setIsDragging(false);
    const dropped = Array.from(event.dataTransfer.files || []);
    if (dropped.length > 0) {
      processSelectedFiles(dropped);
    }
  };

  const removeFile = (key: string) => {
    setFiles((prev) => prev.filter((item) => item.key !== key));
  };

  const validate = () => {
    const nextErrors: Record<string, string> = {};
    if (!form.machine_name.trim()) nextErrors.machine_name = "Название обязательно";
    else if (form.machine_name.trim().length < 3) nextErrors.machine_name = "Минимум 3 символа";
    if (!form.machine_type) nextErrors.machine_type = "Выберите тип";
    if (!form.description.trim()) nextErrors.description = "Описание обязательно";
    else if (form.description.trim().length < 10) nextErrors.description = "Минимум 10 символов";
    if (!form.contact_person.trim()) nextErrors.contact_person = "Контактное лицо обязательно";
    setErrors(nextErrors);
    return Object.keys(nextErrors).length === 0;
  };

  const handleSubmit = async (event: React.FormEvent) => {
    event.preventDefault();
    setSubmitError(null);
    if (!user) return;
    if (!createdRequestIdRef.current && !validate()) return;

    setLoading(true);
    try {
      let requestId = createdRequestIdRef.current;
      if (!requestId) {
        const payload = {
          machine_name: form.machine_name.trim(),
          machine_type: form.machine_type,
          serial_number: form.serial_number.trim() || undefined,
          description: form.description.trim(),
          contact_person: form.contact_person.trim(),
        };
        const payloadSnapshot = JSON.stringify(payload);
        if (
          lastSubmittedPayloadRef.current !== null &&
          lastSubmittedPayloadRef.current !== payloadSnapshot
        ) {
          idempotencyKeyRef.current = generateIdempotencyKey();
        }
        lastSubmittedPayloadRef.current = payloadSnapshot;

        const created = await requestsApi.create(payload, idempotencyKeyRef.current);
        requestId = created.id;
        createdRequestIdRef.current = requestId;
        setCreatedRequestId(requestId);
      }

      for (const item of files) {
        if (item.uploaded) continue;
        await filesApi.upload(requestId, item.file);
        setFiles((prev) =>
          prev.map((current) =>
            current.key === item.key ? { ...current, uploaded: true } : current
          )
        );
      }

      navigate(`/client/requests/${requestId}`);
    } catch (error) {
      const classified = classifyApiError(error, "Не удалось создать заявку. Проверьте данные.");
      if (!createdRequestIdRef.current && classified.status === 409) {
        idempotencyKeyRef.current = generateIdempotencyKey();
        lastSubmittedPayloadRef.current = null;
      }
      setSubmitError({ message: classified.message, kind: classified.kind });
    } finally {
      setLoading(false);
    }
  };

  return (
    <div className="max-w-2xl mx-auto space-y-6">
      <Link
        to="/client/requests"
        className="inline-flex items-center gap-1.5 text-sm text-neutral-500 hover:text-neutral-900 transition-colors"
      >
        <ArrowLeft className="h-4 w-4" />К списку заявок
      </Link>

      <div>
        <h1 className="text-2xl font-bold tracking-tight text-neutral-900">Новая заявка</h1>
        <p className="text-sm text-neutral-500 mt-0.5">
          Опишите проблему и приложите фотографии или документы
        </p>
      </div>

      <Card>
        <CardContent className="pt-6">
          {isRetryUploadMode && (
            <div
              role="status"
              className="mb-4 flex flex-col sm:flex-row sm:items-center justify-between gap-2 rounded-lg border border-amber-200 bg-amber-50 px-3.5 py-2.5 text-sm text-amber-900"
            >
              <span>
                Заявка уже создана, но не все файлы загружены. Поля заявки заблокированы — повторите
                загрузку файлов или откройте заявку.
              </span>
              <Link
                to={`/client/requests/${createdRequestId}`}
                className="shrink-0 font-medium underline hover:text-amber-950"
              >
                Открыть заявку →
              </Link>
            </div>
          )}

          {submitError && (
            <div
              role="alert"
              className="mb-4 rounded-lg border border-red-200 bg-red-50 px-3.5 py-2.5 text-sm text-red-800"
            >
              <span className="font-medium">
                {submitError.kind === "client" ? "Ошибка заполнения: " : "Ошибка сервера: "}
              </span>
              {submitError.message}
            </div>
          )}
          <form onSubmit={handleSubmit} className="space-y-4">
            <Input
              id="machine_name"
              label="Название станка"
              placeholder="Токарный станок 16К20"
              value={form.machine_name}
              onChange={(event) => update("machine_name", event.target.value)}
              error={errors.machine_name}
              disabled={isRetryUploadMode}
              className={disabledFieldClass}
            />

            <Select
              id="machine_type"
              label="Тип станка"
              placeholder="Выберите тип..."
              options={MACHINE_TYPES.map((item) => ({ value: item, label: item }))}
              value={form.machine_type}
              onChange={(event) => update("machine_type", event.target.value)}
              error={errors.machine_type}
              disabled={isRetryUploadMode}
              className={disabledFieldClass}
            />

            <Input
              id="serial_number"
              label="Серийный номер"
              placeholder="Необязательно"
              value={form.serial_number}
              onChange={(event) => update("serial_number", event.target.value)}
              disabled={isRetryUploadMode}
              className={disabledFieldClass}
            />

            <Textarea
              id="description"
              label="Описание проблемы"
              placeholder="Опишите неисправность, симптомы, когда возникла..."
              rows={4}
              value={form.description}
              onChange={(event) => update("description", event.target.value)}
              error={errors.description}
              disabled={isRetryUploadMode}
              className={disabledFieldClass}
            />

            <Input
              id="contact_person"
              label="Контактное лицо"
              placeholder="ФИО ответственного"
              value={form.contact_person}
              onChange={(event) => update("contact_person", event.target.value)}
              error={errors.contact_person}
              disabled={isRetryUploadMode}
              className={disabledFieldClass}
            />

            <div className="space-y-2">
              <label className="block text-sm font-medium text-neutral-700">
                Файлы (до {MAX_FILES} файлов, JPEG/PNG/WEBP/PDF, max 10 МБ)
              </label>
              <label
                htmlFor="file-upload"
                onDragOver={handleDragOver}
                onDragLeave={handleDragLeave}
                onDrop={handleDrop}
                className={cn(
                  "flex flex-col items-center justify-center w-full h-32 rounded-lg border-2 border-dashed cursor-pointer transition-colors",
                  isDragging
                    ? "border-neutral-900 bg-neutral-100"
                    : files.length > 0
                      ? "border-neutral-300 bg-neutral-50 hover:bg-neutral-100"
                      : "border-neutral-300 hover:border-neutral-400 hover:bg-neutral-50"
                )}
              >
                <Upload className="h-6 w-6 text-neutral-400 mb-2" />
                <span className="text-xs text-neutral-500">
                  Нажмите для загрузки или перетащите файлы
                </span>
                <input
                  id="file-upload"
                  type="file"
                  multiple
                  accept="image/jpeg,image/png,image/webp,application/pdf"
                  onChange={handleFiles}
                  className="hidden"
                />
              </label>

              {fileError && (
                <div
                  role="alert"
                  className="rounded-lg border border-amber-200 bg-amber-50 px-3 py-2 text-xs text-amber-800"
                >
                  {fileError}
                </div>
              )}

              {files.length > 0 && (
                <div className="flex flex-wrap gap-2 mt-2">
                  {files.map((item) => (
                    <div
                      key={item.key}
                      className="flex items-center gap-2 bg-neutral-100 rounded-lg px-3 py-2 text-sm"
                    >
                      {item.uploaded ? (
                        <CheckCircle2 className="h-4 w-4 text-emerald-600 shrink-0" />
                      ) : item.file.type === "application/pdf" ? (
                        <FileText className="h-4 w-4 text-neutral-500 shrink-0" />
                      ) : (
                        <Image className="h-4 w-4 text-neutral-500 shrink-0" />
                      )}
                      <span className="text-neutral-700 truncate max-w-[150px]">
                        {item.file.name}
                      </span>
                      <span className="text-neutral-400 text-xs">
                        ({(item.file.size / 1024 / 1024).toFixed(1)} МБ)
                      </span>
                      {!item.uploaded && (
                        <button
                          type="button"
                          onClick={() => removeFile(item.key)}
                          aria-label={`Удалить ${item.file.name}`}
                          className="text-neutral-400 hover:text-red-500"
                        >
                          <X className="h-3.5 w-3.5" />
                        </button>
                      )}
                    </div>
                  ))}
                </div>
              )}
            </div>

            <div className="flex justify-end gap-3 pt-4 border-t border-neutral-200">
              <Button type="button" variant="secondary" onClick={() => navigate(-1)}>
                Отмена
              </Button>
              <Button type="submit" loading={loading}>
                {isRetryUploadMode ? "Повторить загрузку файлов" : "Создать заявку"}
              </Button>
            </div>
          </form>
        </CardContent>
      </Card>
    </div>
  );
}
