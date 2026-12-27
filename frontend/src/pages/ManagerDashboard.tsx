import { useCallback, useEffect, useState } from "react";
import { Link } from "react-router-dom";
import {
  AlertTriangle,
  ArrowRight,
  CheckCircle,
  Clock,
  Download,
  FileText,
  PauseCircle,
  Users,
  Wrench,
} from "lucide-react";
import { Button } from "../shared/ui/Button";
import { Card, CardContent, CardHeader, CardTitle } from "../shared/ui/Card";
import { CardSkeleton } from "../shared/ui/Skeleton";
import { StatusBadge } from "../shared/ui/StatusBadge";
import { STATUS_CONFIG } from "../shared/lib/constants";
import {
  escapeCsvCell,
  extractApiError,
  formatDate,
  formatLocalDateInput,
  formatLocalDateRangeBoundary,
} from "../shared/lib/utils";
import { requestsApi } from "../services/api";
import type { PeriodReport, RepairRequest, StatusStats, TechnicianWorkload } from "../shared/types";

export default function ManagerDashboard() {
  const [stats, setStats] = useState<StatusStats | null>(null);
  const [requests, setRequests] = useState<RepairRequest[]>([]);
  const [unassigned, setUnassigned] = useState<RepairRequest[]>([]);
  const [unassignedTotal, setUnassignedTotal] = useState(0);
  const [techWorkload, setTechWorkload] = useState<TechnicianWorkload[]>([]);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState("");
  const [reportFrom, setReportFrom] = useState(() => {
    const d = new Date();
    d.setDate(d.getDate() - 30);
    return formatLocalDateInput(d);
  });
  const [reportTo, setReportTo] = useState(() => formatLocalDateInput(new Date()));
  const [report, setReport] = useState<PeriodReport | null>(null);
  const [reportLoading, setReportLoading] = useState(false);
  const [reportError, setReportError] = useState("");

  const load = useCallback(async () => {
    setLoading(true);
    setLoadError("");
    try {
      const [statsResponse, allRequests, unassignedResponse, workloadResponse] = await Promise.all([
        requestsApi.getStats(),
        requestsApi.getAll({ page: 1, limit: 5, sort: "created_at", order: "desc" }),
        requestsApi.getAll({
          unassigned: true,
          page: 1,
          limit: 5,
          sort: "created_at",
          order: "desc",
        }),
        requestsApi.getWorkload(),
      ]);
      setStats(statsResponse);
      setRequests(allRequests.data);
      setUnassigned(unassignedResponse.data);
      setUnassignedTotal(unassignedResponse.meta.total);
      setTechWorkload(workloadResponse);
    } catch (error) {
      setLoadError(extractApiError(error, "Не удалось загрузить данные панели менеджера"));
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  const handleGenerateReport = async () => {
    setReportError("");
    const fromIso = formatLocalDateRangeBoundary(reportFrom, false);
    const toIso = formatLocalDateRangeBoundary(reportTo, true);
    if (!fromIso || !toIso) {
      setReportError("Укажите корректные даты начала и окончания периода");
      return;
    }
    setReportLoading(true);
    try {
      const data = await requestsApi.getReport({
        from: fromIso,
        to: toIso,
      });
      setReport(data);
    } catch (error) {
      setReportError(extractApiError(error, "Не удалось сформировать отчёт за период"));
    } finally {
      setReportLoading(false);
    }
  };

  const handleExportCsv = () => {
    if (!report) return;
    const header = ["ID", "Станок", "Тип", "Клиент", "Статус", "Техник", "Создана"];
    const rows = report.requests.map((r) => [
      r.id,
      r.machine_name,
      r.machine_type,
      r.client_name || "",
      r.status,
      r.assigned_technician_name || "Не назначен",
      r.created_at,
    ]);
    const csv = [header, ...rows]
      .map((row) => row.map((cell) => escapeCsvCell(cell)).join(";"))
      .join("\n");
    const blob = new Blob(["\uFEFF" + csv], { type: "text/csv;charset=utf-8;" });
    const url = URL.createObjectURL(blob);
    const link = document.createElement("a");
    link.href = url;
    link.download = `stankevich-report-${reportFrom}_${reportTo}.csv`;
    document.body.appendChild(link);
    link.click();
    document.body.removeChild(link);
    window.setTimeout(() => URL.revokeObjectURL(url), 1000);
  };

  const statCards = [
    { key: "new" as const, label: "Новые", icon: FileText, color: STATUS_CONFIG.new.color },
    {
      key: "in_progress" as const,
      label: "В процессе",
      icon: Clock,
      color: STATUS_CONFIG.in_progress.color,
    },
    {
      key: "paused" as const,
      label: "На паузе",
      icon: PauseCircle,
      color: STATUS_CONFIG.paused.color,
    },
    { key: "done" as const, label: "Готово", icon: CheckCircle, color: STATUS_CONFIG.done.color },
  ];

  return (
    <div className="space-y-8">
      <div>
        <h1 className="text-2xl font-bold tracking-tight text-neutral-900">Панель менеджера</h1>
        <p className="text-sm text-neutral-500 mt-0.5">Управление заявками и техниками</p>
      </div>

      {loadError && (
        <div
          role="alert"
          className="flex flex-col sm:flex-row sm:items-center justify-between gap-3 rounded-lg border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-700"
        >
          <span>{loadError}</span>
          <Button size="sm" variant="secondary" onClick={() => void load()}>
            Повторить
          </Button>
        </div>
      )}

      {loading ? (
        <CardSkeleton count={4} />
      ) : stats ? (
        <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-4">
          {statCards.map((card) => (
            <Card key={card.key} className="relative overflow-hidden">
              <div
                className="absolute top-0 right-0 w-20 h-20 rounded-bl-full opacity-10"
                style={{ backgroundColor: card.color }}
              />
              <CardHeader className="pb-2">
                <div className="flex items-center gap-2">
                  <card.icon className="h-4 w-4" style={{ color: card.color }} />
                  <CardTitle className="text-sm font-medium text-neutral-600">
                    {card.label}
                  </CardTitle>
                </div>
              </CardHeader>
              <CardContent>
                <p className="text-3xl font-bold" style={{ color: card.color }}>
                  {stats[card.key]}
                </p>
              </CardContent>
            </Card>
          ))}
        </div>
      ) : null}

      <div className="grid grid-cols-1 lg:grid-cols-2 gap-6">
        <Card>
          <CardHeader className="flex flex-row items-center justify-between">
            <CardTitle className="flex items-center gap-2">
              <AlertTriangle className="h-4 w-4 text-amber-500" />
              Без техника
              {!loading && !loadError && unassignedTotal > 0 && (
                <span className="rounded-full bg-amber-100 px-2 py-0.5 text-xs font-medium text-amber-800">
                  {unassignedTotal}
                </span>
              )}
            </CardTitle>
            <Link
              to="/manager/requests"
              className="text-sm text-neutral-500 hover:text-neutral-900 flex items-center gap-1"
            >
              Все
              <ArrowRight className="h-3.5 w-3.5" />
            </Link>
          </CardHeader>
          <CardContent>
            {loading ? (
              <div className="space-y-3">
                {Array.from({ length: 3 }).map((_, index) => (
                  <div key={index} className="flex gap-3 items-center">
                    <div className="skeleton h-4 w-32" />
                    <div className="skeleton h-6 w-16 rounded-full" />
                  </div>
                ))}
              </div>
            ) : loadError ? (
              <p className="text-sm text-red-600 text-center py-4">{loadError}</p>
            ) : unassignedTotal === 0 ? (
              <p className="text-sm text-neutral-400 text-center py-4">Все заявки назначены</p>
            ) : (
              <div className="space-y-2">
                {unassigned.map((request) => (
                  <div
                    key={request.id}
                    className="flex items-center justify-between p-3 rounded-lg border border-neutral-100 hover:bg-neutral-50 transition-colors"
                  >
                    <div className="min-w-0 flex-1">
                      <p className="text-sm font-medium text-neutral-900 truncate">
                        {request.machine_name}
                      </p>
                      <p className="text-xs text-neutral-500">
                        {request.client_name} · {formatDate(request.created_at)}
                      </p>
                    </div>
                    <div className="flex items-center gap-2 ml-3">
                      <StatusBadge status={request.status} />
                      <Link
                        to={`/manager/requests/${request.id}`}
                        className="text-xs text-neutral-500 hover:text-neutral-900 shrink-0"
                      >
                        Открыть →
                      </Link>
                    </div>
                  </div>
                ))}
                {unassignedTotal > unassigned.length && (
                  <p className="pt-1 text-xs text-neutral-500 text-right">
                    Показано {unassigned.length} из {unassignedTotal} неназначенных заявок
                  </p>
                )}
              </div>
            )}
          </CardContent>
        </Card>

        <Card>
          <CardHeader className="flex flex-row items-center justify-between">
            <CardTitle className="flex items-center gap-2">
              <Users className="h-4 w-4" />
              Загрузка техников
            </CardTitle>
          </CardHeader>
          <CardContent>
            {loading ? (
              <div className="space-y-3">
                {Array.from({ length: 3 }).map((_, index) => (
                  <div key={index} className="flex gap-3 items-center">
                    <div className="skeleton h-9 w-9 rounded-full" />
                    <div className="skeleton h-4 w-24" />
                  </div>
                ))}
              </div>
            ) : loadError ? (
              <p className="text-sm text-red-600 text-center py-4">{loadError}</p>
            ) : techWorkload.length === 0 ? (
              <p className="text-sm text-neutral-400 text-center py-4">Нет активных техников</p>
            ) : (
              <div className="space-y-2">
                {techWorkload.map((tech) => (
                  <div
                    key={tech.technician_id}
                    className="flex items-center justify-between p-3 rounded-lg border border-neutral-100"
                  >
                    <div className="flex items-center gap-3">
                      <div className="h-9 w-9 rounded-full bg-emerald-100 flex items-center justify-center text-emerald-700 text-sm font-medium">
                        {tech.technician_name.charAt(0)}
                      </div>
                      <div>
                        <p className="text-sm font-medium text-neutral-900">
                          {tech.technician_name}
                        </p>
                        <p className="text-xs text-neutral-500">
                          Всего: {tech.total} · Готово: {tech.done}
                        </p>
                      </div>
                    </div>
                    <div className="flex items-center gap-2">
                      <Wrench className="h-4 w-4 text-neutral-400" />
                      <span className="text-sm font-semibold text-neutral-900">
                        {tech.active} активных
                      </span>
                    </div>
                  </div>
                ))}
              </div>
            )}
          </CardContent>
        </Card>
      </div>

      <Card>
        <CardHeader className="flex flex-row items-center justify-between">
          <CardTitle>Последние заявки</CardTitle>
          <Link
            to="/manager/requests"
            className="text-sm text-neutral-500 hover:text-neutral-900 flex items-center gap-1"
          >
            Все заявки
            <ArrowRight className="h-3.5 w-3.5" />
          </Link>
        </CardHeader>
        <CardContent>
          {loading ? (
            <div className="space-y-3">
              {Array.from({ length: 3 }).map((_, index) => (
                <div key={index} className="flex gap-4 items-center">
                  <div className="skeleton h-4 w-36" />
                  <div className="skeleton h-6 w-20 rounded-full" />
                  <div className="skeleton h-4 w-24" />
                </div>
              ))}
            </div>
          ) : loadError ? (
            <p className="text-sm text-red-600 text-center py-4">{loadError}</p>
          ) : (
            <div className="overflow-x-auto">
              <table className="w-full text-sm">
                <thead>
                  <tr className="border-b border-neutral-200">
                    <th className="text-left py-3 px-2 font-medium text-neutral-500 text-xs uppercase tracking-wider">
                      Станок
                    </th>
                    <th className="text-left py-3 px-2 font-medium text-neutral-500 text-xs uppercase tracking-wider hidden sm:table-cell">
                      Клиент
                    </th>
                    <th className="text-left py-3 px-2 font-medium text-neutral-500 text-xs uppercase tracking-wider">
                      Статус
                    </th>
                    <th className="text-left py-3 px-2 font-medium text-neutral-500 text-xs uppercase tracking-wider hidden md:table-cell">
                      Техник
                    </th>
                    <th className="text-left py-3 px-2 font-medium text-neutral-500 text-xs uppercase tracking-wider hidden sm:table-cell">
                      Дата
                    </th>
                    <th className="text-right py-3 px-2 font-medium text-neutral-500 text-xs uppercase tracking-wider" />
                  </tr>
                </thead>
                <tbody>
                  {requests.map((request) => (
                    <tr
                      key={request.id}
                      className="border-b border-neutral-100 last:border-0 hover:bg-neutral-50 transition-colors"
                    >
                      <td className="py-3 px-2 font-medium text-neutral-900">
                        {request.machine_name}
                      </td>
                      <td className="py-3 px-2 text-neutral-600 hidden sm:table-cell">
                        {request.client_name}
                      </td>
                      <td className="py-3 px-2">
                        <StatusBadge status={request.status} />
                      </td>
                      <td className="py-3 px-2 text-neutral-600 hidden md:table-cell">
                        {request.assigned_technician_name || (
                          <span className="text-amber-600 text-xs font-medium">Не назначен</span>
                        )}
                      </td>
                      <td className="py-3 px-2 text-neutral-500 hidden sm:table-cell">
                        {formatDate(request.created_at)}
                      </td>
                      <td className="py-3 px-2 text-right">
                        <Link
                          to={`/manager/requests/${request.id}`}
                          className="text-sm text-neutral-500 hover:text-neutral-900"
                        >
                          →
                        </Link>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </CardContent>
      </Card>

      <Card>
        <CardHeader className="flex flex-col sm:flex-row sm:items-center justify-between gap-3">
          <div>
            <CardTitle>Отчёт по заявкам за период</CardTitle>
            <p className="text-xs text-neutral-500 mt-0.5">
              Агрегированная сводка и выгрузка реестра в CSV
            </p>
          </div>
          <div className="flex flex-wrap items-center gap-2">
            <label className="text-xs text-neutral-600 flex items-center gap-1">
              С
              <input
                type="date"
                value={reportFrom}
                onChange={(e) => setReportFrom(e.target.value)}
                className="rounded-lg border border-neutral-300 px-2.5 py-1.5 text-xs text-neutral-900"
              />
            </label>
            <label className="text-xs text-neutral-600 flex items-center gap-1">
              По
              <input
                type="date"
                value={reportTo}
                onChange={(e) => setReportTo(e.target.value)}
                className="rounded-lg border border-neutral-300 px-2.5 py-1.5 text-xs text-neutral-900"
              />
            </label>
            <Button size="sm" onClick={handleGenerateReport} loading={reportLoading}>
              Сформировать
            </Button>
            {report && (
              <Button size="sm" variant="secondary" onClick={handleExportCsv}>
                <Download className="h-3.5 w-3.5" />
                CSV
              </Button>
            )}
          </div>
        </CardHeader>
        <CardContent>
          {reportError && (
            <div
              role="alert"
              className="mb-3 rounded-lg border border-red-200 bg-red-50 px-3 py-2 text-sm text-red-700"
            >
              {reportError}
            </div>
          )}
          {report ? (
            <div className="space-y-3">
              {report.truncated && (
                <div
                  role="alert"
                  className="rounded-lg border border-amber-200 bg-amber-50 px-3 py-2 text-xs text-amber-900"
                >
                  Показаны первые {report.returned_count ?? report.requests.length} из{" "}
                  {report.total} заявок; сводные показатели рассчитаны по полному периоду. Для
                  выгрузки остальных записей сузьте интервал дат.
                </div>
              )}
              <div className="grid grid-cols-2 sm:grid-cols-5 gap-3 text-center">
                <div className="rounded-lg border border-neutral-200 p-3">
                  <div className="text-xs text-neutral-500">Всего</div>
                  <div className="text-xl font-bold text-neutral-900">{report.total}</div>
                </div>
                <div className="rounded-lg border border-neutral-200 p-3">
                  <div className="text-xs text-neutral-500">Новые</div>
                  <div className="text-xl font-bold text-blue-600">{report.by_status.new}</div>
                </div>
                <div className="rounded-lg border border-neutral-200 p-3">
                  <div className="text-xs text-neutral-500">В работе</div>
                  <div className="text-xl font-bold text-amber-600">
                    {report.by_status.in_progress}
                  </div>
                </div>
                <div className="rounded-lg border border-neutral-200 p-3">
                  <div className="text-xs text-neutral-500">На паузе</div>
                  <div className="text-xl font-bold text-red-600">{report.by_status.paused}</div>
                </div>
                <div className="rounded-lg border border-neutral-200 p-3">
                  <div className="text-xs text-neutral-500">Готово</div>
                  <div className="text-xl font-bold text-emerald-600">{report.by_status.done}</div>
                </div>
              </div>
              {report.by_technician.length > 0 && (
                <p className="text-xs text-neutral-600">
                  Загрузка исполнителей:{" "}
                  {report.by_technician
                    .map(
                      (t) =>
                        `${t.technician_name} (${t.total}: в работе ${t.active}, готово ${t.done})`
                    )
                    .join(" · ")}
                </p>
              )}
            </div>
          ) : (
            <p className="text-sm text-neutral-500">
              Выберите интервал дат и нажмите «Сформировать» для получения сводки за период.
            </p>
          )}
        </CardContent>
      </Card>
    </div>
  );
}
