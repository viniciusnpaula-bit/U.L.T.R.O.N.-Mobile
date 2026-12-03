import 'dart:convert';

import 'package:flutter/services.dart';
import 'package:path/path.dart' as p;
import 'package:sqflite/sqflite.dart';

import '../core/security/action_gate.dart';
import '../core/security/auth_gate.dart';
import 'audit_log_service.dart';

class WorkflowDefinition {
  const WorkflowDefinition({
    required this.id,
    required this.name,
    required this.stepsPayload,
    this.scheduleSpec = '',
    this.nextRunMs,
    this.intervalMinutes = 0,
    this.enabled = true,
    this.lastRunMs,
    this.lastStatus = 'IDLE',
  });

  factory WorkflowDefinition.fromRow(Map<String, Object?> row) =>
      WorkflowDefinition(
        id: (row['id'] as num).toInt(),
        name: (row['name'] as String? ?? '').trim(),
        stepsPayload: (row['steps_payload'] as String? ?? '').trim(),
        scheduleSpec: (row['schedule_spec'] as String? ?? '').trim(),
        nextRunMs: (row['next_run_ms'] as num?)?.toInt(),
        intervalMinutes: (row['interval_minutes'] as num?)?.toInt() ?? 0,
        enabled: ((row['enabled'] as num?)?.toInt() ?? 1) == 1,
        lastRunMs: (row['last_run_ms'] as num?)?.toInt(),
        lastStatus: (row['last_status'] as String? ?? 'IDLE').trim(),
      );

  final int id;
  final String name;
  final String stepsPayload;
  final String scheduleSpec;
  final int? nextRunMs;
  final int intervalMinutes;
  final bool enabled;
  final int? lastRunMs;
  final String lastStatus;

  static String _two(int v) => v.toString().padLeft(2, '0');

  String get formattedNextRun {
    if (nextRunMs == null || nextRunMs! <= 0) return 'manual';
    final dt = DateTime.fromMillisecondsSinceEpoch(nextRunMs!);
    final base =
        '${_two(dt.day)}/${_two(dt.month)} ${_two(dt.hour)}:${_two(dt.minute)}';
    if (intervalMinutes > 0) {
      return '$base (a cada ${intervalMinutes}m)';
    }
    return base;
  }

  String formatLine() =>
      '• [#$id] $name — Agendamento: $formattedNextRun • Passos: $stepsPayload [$lastStatus]';
}

class WorkflowExecutionResult {
  const WorkflowExecutionResult({
    required this.flowId,
    required this.flowName,
    required this.executed,
    required this.blockedByAuthGate,
    required this.logs,
    required this.message,
    this.pausedForConfirmation = false,
    this.completedSteps = 0,
    this.totalSteps = 0,
  });

  final int flowId;
  final String flowName;
  final bool executed;
  final bool blockedByAuthGate;
  final List<String> logs;
  final String message;
  final bool pausedForConfirmation;
  final int completedSteps;
  final int totalSteps;
}

class WorkflowStepResult {
  const WorkflowStepResult({
    required this.outcome,
    required this.log,
  });

  final ExecutionOutcome outcome;
  final String log;
}

class WorkflowCheckpoint {
  const WorkflowCheckpoint({
    required this.flowId,
    required this.nextStepIndex,
    required this.completedSteps,
    required this.status,
    required this.pausedReason,
    required this.updatedMs,
  });

  factory WorkflowCheckpoint.fromRow(Map<String, Object?> row) {
    final rawJson = (row['completed_steps_json'] as String?) ?? '[]';
    List<String> steps = const [];
    try {
      final decoded = jsonDecode(rawJson);
      if (decoded is List) {
        steps = decoded.map((e) => e.toString()).toList();
      }
    } catch (_) {}
    return WorkflowCheckpoint(
      flowId: (row['flow_id'] as num).toInt(),
      nextStepIndex: (row['next_step_index'] as num).toInt(),
      completedSteps: steps,
      status: (row['status'] as String? ?? 'PAUSED_UNCERTAIN').trim(),
      pausedReason: (row['paused_reason'] as String? ?? '').trim(),
      updatedMs: (row['updated_ms'] as num?)?.toInt() ?? 0,
    );
  }

  final int flowId;
  final int nextStepIndex;
  final List<String> completedSteps;
  final String status;
  final String pausedReason;
  final int updatedMs;
}

typedef WorkflowStepExecutor = Future<WorkflowStepResult> Function(
  String stepTag, {
  required bool isBackgroundTrigger,
});

class ParsedScheduleSpec {
  const ParsedScheduleSpec({
    required this.label,
    required this.nextRunAt,
    this.intervalMinutes = 0,
  });

  final String label;
  final DateTime nextRunAt;
  final int intervalMinutes;
}

class ParsedScheduledActionDraft {
  const ParsedScheduledActionDraft({
    required this.flowName,
    required this.stepsPayload,
    required this.scheduleSpec,
    required this.parsedSchedule,
    required this.actionSummary,
  });

  final String flowName;
  final String stepsPayload;
  final String scheduleSpec;
  final ParsedScheduleSpec parsedSchedule;
  final String actionSummary;
}

typedef WorkflowActionsExecutor = Future<List<String>> Function(
  String stepsPayload, {
  required bool isBackgroundTrigger,
});

/// Agendador e executor de Fluxos Dinâmicos (`[ACTION:FLOW_CREATE]`, `[ACTION:FLOW_LIST]`,
/// `[ACTION:FLOW_RUN]`, `[ACTION:FLOW_SCHEDULE]`, `[ACTION:FLOW_DELETE]`).
///
/// Respeita estritamente [AuthGate] e [ActionGate]:
/// - Se um fluxo agendado disparar em segundo plano (ou com sessão sem o nível exigido),
///   qualquer ação `sensitive` ou `critical` é **bloqueada automaticamente** (fail-closed)
///   e jamais executa silenciosamente sem sessão autorizada.
class WorkflowSchedulerService {
  WorkflowSchedulerService._(
    this._db, {
    MethodChannel? channel,
  }) : _channel = channel ??
            const MethodChannel('com.viniciusnpaula.ultron_mobile/device');

  final Database _db;
  final MethodChannel _channel;
  final ActionGate actionGate = const ActionGate();
  static WorkflowSchedulerService? _sharedInstance;

  static Future<WorkflowSchedulerService> instance({
    MethodChannel? channel,
  }) async {
    if (_sharedInstance != null && _sharedInstance!._db.isOpen) {
      return _sharedInstance!;
    }
    final svc = await open(channel: channel);
    _sharedInstance = svc;
    return svc;
  }

  static Future<WorkflowSchedulerService> open({
    Database? database,
    String? dbPath,
    MethodChannel? channel,
  }) async {
    late final Database db;
    if (database != null) {
      db = database;
    } else {
      final resolved =
          dbPath ?? p.join(await getDatabasesPath(), 'ultron_workflows.db');
      db = await openDatabase(resolved, version: 1);
    }
    await db.execute('''
      CREATE TABLE IF NOT EXISTS workflows (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        name TEXT NOT NULL UNIQUE,
        steps_payload TEXT NOT NULL,
        schedule_spec TEXT NOT NULL DEFAULT '',
        next_run_ms INTEGER,
        interval_minutes INTEGER NOT NULL DEFAULT 0,
        enabled INTEGER NOT NULL DEFAULT 1,
        last_run_ms INTEGER,
        last_status TEXT NOT NULL DEFAULT 'IDLE'
      )
    ''');
    await db.execute('''
      CREATE TABLE IF NOT EXISTS workflow_checkpoints (
        flow_id INTEGER PRIMARY KEY,
        next_step_index INTEGER NOT NULL DEFAULT 0,
        completed_steps_json TEXT NOT NULL DEFAULT '[]',
        status TEXT NOT NULL DEFAULT 'RUNNING',
        paused_reason TEXT NOT NULL DEFAULT '',
        updated_ms INTEGER NOT NULL
      )
    ''');
    return WorkflowSchedulerService._(db, channel: channel);
  }

  static String normalizeFlowName(String raw) {
    final clean = raw.trim().replaceAll(RegExp(r'\s+'), '_');
    if (clean.isEmpty) {
      throw ArgumentError('Nome do fluxo não pode ser vazio.');
    }
    return clean;
  }

  /// Normaliza uma lista de passos (ex: `"TORCH_ON -> VOLUME_SET:30 -> SKILL:modo_estudo"`
  /// ou tags `[ACTION:...]`) para tags `[ACTION:...]` canônicas.
  static String normalizeStepsPayload(String rawSteps) {
    final trimmed = rawSteps.trim();
    if (trimmed.isEmpty) {
      throw ArgumentError('O fluxo deve conter ao menos uma ação ou skill.');
    }
    if (RegExp(r'\[(?:ACTION|HTTP):', caseSensitive: false).hasMatch(trimmed)) {
      return trimmed;
    }
    final tokens = trimmed
        .split(RegExp(r'\s*(?:->|;|,|\+)\s*'))
        .map((s) => s.trim())
        .where((s) => s.isNotEmpty)
        .toList();
    if (tokens.isEmpty) {
      throw ArgumentError('O fluxo deve conter ao menos uma ação válida.');
    }
    return tokens.map((token) {
      if (token.startsWith('[') && token.endsWith(']')) return token;
      final upper = token.toUpperCase();
      if (upper.startsWith('ACTION:')) return '[$token]';
      return '[ACTION:$token]';
    }).join(' ');
  }

  /// Extrai todas as tags `[ACTION:...]` / `[HTTP:...]` contidas no payload do fluxo.
  static List<String> extractActionTags(String stepsPayload) {
    final pattern = RegExp(
      r'\[(?:ACTION:((?:(?:\[\s*[xX ]?\s*\])|[^\]])+)|HTTP:(GET|POST|PUT|PATCH|DELETE):([^\]]+))\]',
      caseSensitive: false,
    );
    return pattern.allMatches(stepsPayload).map((m) => m.group(0)!).toList();
  }

  /// FLOW_CREATE: Cria ou atualiza um fluxo encadeado, opcionalmente com agendamento inicial.
  Future<WorkflowDefinition> createFlow({
    required String name,
    required String stepsPayload,
    String scheduleSpec = '',
    DateTime? now,
  }) async {
    final cleanName = normalizeFlowName(name);
    final normalizedSteps = normalizeStepsPayload(stepsPayload);
    final parsedSchedule = scheduleSpec.trim().isEmpty
        ? null
        : parseScheduleSpec(scheduleSpec, now: now);

    final nextRunMs = parsedSchedule?.nextRunAt.millisecondsSinceEpoch;
    final intervalMins = parsedSchedule?.intervalMinutes ?? 0;
    final specLabel = parsedSchedule?.label ?? '';

    final existing = await findFlow(cleanName);
    late final int flowId;
    if (existing != null) {
      flowId = existing.id;
      await _db.update(
        'workflows',
        {
          'name': cleanName,
          'steps_payload': normalizedSteps,
          'schedule_spec': specLabel,
          'next_run_ms': nextRunMs,
          'interval_minutes': intervalMins,
          'enabled': 1,
        },
        where: 'id = ?',
        whereArgs: [flowId],
      );
    } else {
      flowId = await _db.insert('workflows', {
        'name': cleanName,
        'steps_payload': normalizedSteps,
        'schedule_spec': specLabel,
        'next_run_ms': nextRunMs,
        'interval_minutes': intervalMins,
        'enabled': 1,
        'last_status': 'IDLE',
      });
    }

    if (nextRunMs != null) {
      await _scheduleNativeAlarm(
        flowId: flowId,
        name: cleanName,
        triggerAtMs: nextRunMs,
        intervalMinutes: intervalMins,
      );
    }

    return (await findFlow('$flowId'))!;
  }

  /// FLOW_SCHEDULE: Define ou atualiza o horário/periodicidade de um fluxo existente.
  Future<WorkflowDefinition> scheduleFlow({
    required String nameOrId,
    required String scheduleSpec,
    DateTime? now,
  }) async {
    final target = await findFlow(nameOrId);
    if (target == null) {
      throw ArgumentError('Fluxo "$nameOrId" não encontrado.');
    }
    final parsed = parseScheduleSpec(scheduleSpec, now: now);
    if (parsed == null) {
      throw ArgumentError('Especificação de horário inválida: "$scheduleSpec"');
    }
    final nextMs = parsed.nextRunAt.millisecondsSinceEpoch;
    await _db.update(
      'workflows',
      {
        'schedule_spec': parsed.label,
        'next_run_ms': nextMs,
        'interval_minutes': parsed.intervalMinutes,
        'enabled': 1,
      },
      where: 'id = ?',
      whereArgs: [target.id],
    );

    await _scheduleNativeAlarm(
      flowId: target.id,
      name: target.name,
      triggerAtMs: nextMs,
      intervalMinutes: parsed.intervalMinutes,
    );

    return (await findFlow('${target.id}'))!;
  }

  /// FLOW_LIST: Lista todos os fluxos cadastrados.
  Future<List<WorkflowDefinition>> listFlows() async {
    final rows = await _db.query('workflows', orderBy: 'id ASC');
    return rows.map(WorkflowDefinition.fromRow).toList();
  }

  /// Busca um fluxo por ID numérico ou nome.
  Future<WorkflowDefinition?> findFlow(String nameOrId) async {
    final clean = nameOrId.trim().replaceFirst(RegExp(r'^#'), '').trim();
    if (clean.isEmpty) return null;

    final asId = int.tryParse(clean);
    if (asId != null) {
      final byId = await _db.query(
        'workflows',
        where: 'id = ?',
        whereArgs: [asId],
        limit: 1,
      );
      if (byId.isNotEmpty) return WorkflowDefinition.fromRow(byId.first);
    }

    final normalized = clean.replaceAll(RegExp(r'\s+'), '_').toLowerCase();
    final all = await listFlows();
    for (final f in all) {
      if (f.name.toLowerCase() == normalized ||
          f.name.toLowerCase().contains(normalized)) {
        return f;
      }
    }
    return null;
  }

  /// FLOW_DELETE: Remove um fluxo do SQLite e cancela seu alarme nativo (`AlarmManager`).
  Future<WorkflowDefinition?> deleteFlow(String nameOrId) async {
    final target = await findFlow(nameOrId);
    if (target == null) return null;

    await _db.delete('workflows', where: 'id = ?', whereArgs: [target.id]);
    try {
      await _channel.invokeMethod<bool>('cancelWorkflowAlarm', {
        'id': target.id,
      });
    } catch (_) {}
    return target;
  }

  /// Ativa ou pausa um fluxo agendado sem removê-lo do histórico.
  Future<WorkflowDefinition> setFlowEnabled(
    String nameOrId,
    bool enabled, {
    DateTime? now,
  }) async {
    final target = await findFlow(nameOrId);
    if (target == null) {
      throw ArgumentError('Fluxo "$nameOrId" não encontrado.');
    }
    final ref = now ?? DateTime.now();

    if (!enabled) {
      await _db.update(
        'workflows',
        {'enabled': 0},
        where: 'id = ?',
        whereArgs: [target.id],
      );
      try {
        await _channel.invokeMethod<bool>('cancelWorkflowAlarm', {
          'id': target.id,
        });
      } catch (_) {}
      return (await findFlow('${target.id}'))!;
    }

    int? nextMs = target.nextRunMs;
    var intervalMins = target.intervalMinutes;
    var scheduleLabel = target.scheduleSpec;

    if (nextMs == null || nextMs <= ref.millisecondsSinceEpoch) {
      final reparsed = target.scheduleSpec.isNotEmpty
          ? parseScheduleSpec(target.scheduleSpec, now: ref)
          : null;
      if (reparsed != null) {
        nextMs = reparsed.nextRunAt.millisecondsSinceEpoch;
        intervalMins = reparsed.intervalMinutes;
        scheduleLabel = reparsed.label;
      } else if (intervalMins > 0) {
        nextMs = ref.add(Duration(minutes: intervalMins)).millisecondsSinceEpoch;
      } else {
        nextMs = null;
      }
    }

    await _db.update(
      'workflows',
      {
        'enabled': 1,
        'next_run_ms': nextMs,
        'interval_minutes': intervalMins,
        'schedule_spec': scheduleLabel,
      },
      where: 'id = ?',
      whereArgs: [target.id],
    );

    if (nextMs != null) {
      await _scheduleNativeAlarm(
        flowId: target.id,
        name: target.name,
        triggerAtMs: nextMs,
        intervalMinutes: intervalMins,
      );
    }

    return (await findFlow('${target.id}'))!;
  }

  /// Reagenda no `AlarmManager` todos os fluxos habilitados futuros (e avança recorrentes vencidos).
  Future<int> reschedulePendingAlarms({DateTime? now}) async {
    final ref = now ?? DateTime.now();
    final nowMs = ref.millisecondsSinceEpoch;
    final rows = await _db.query(
      'workflows',
      where: 'enabled = 1 AND next_run_ms IS NOT NULL',
      orderBy: 'next_run_ms ASC',
    );
    var count = 0;
    for (final row in rows) {
      final flow = WorkflowDefinition.fromRow(row);
      var triggerMs = flow.nextRunMs;
      if (triggerMs == null) continue;
      if (triggerMs <= nowMs) {
        if (flow.intervalMinutes > 0) {
          final stepMs = flow.intervalMinutes * 60000;
          while (triggerMs! <= nowMs) {
            triggerMs += stepMs;
          }
          await _db.update(
            'workflows',
            {'next_run_ms': triggerMs},
            where: 'id = ?',
            whereArgs: [flow.id],
          );
        } else {
          continue;
        }
      }
      await _scheduleNativeAlarm(
        flowId: flow.id,
        name: flow.name,
        triggerAtMs: triggerMs,
        intervalMinutes: flow.intervalMinutes,
      );
      count++;
    }
    return count;
  }

  /// FLOW_RUN: Executa um fluxo validando cada ação pelo [ActionGate] e [AuthGate].
  ///
  /// Regra de segurança obrigatória:
  /// - Em execuções automáticas/agendadas (`isBackgroundTrigger: true`), ações
  ///   `RiskLevel.sensitive` ou `RiskLevel.critical` NUNCA executam silenciosamente
  ///   sem sessão autorizada; se a sessão estiver bloqueada (`locked` / `guarded`)
  ///   ou não tiver nível soberano (`sovereign`), o fluxo é bloqueado com status
  ///   `BLOCKED_AUTH_GATE`.
  Future<WorkflowExecutionResult> runFlow(
    String nameOrId, {
    required WorkflowActionsExecutor executor,
    AuthGate? authGate,
    bool isBackgroundTrigger = false,
    DateTime? now,
  }) async {
    final flow = await findFlow(nameOrId);
    if (flow == null) {
      throw ArgumentError('Fluxo "$nameOrId" não encontrado.');
    }

    final tags = extractActionTags(flow.stepsPayload);
    final currentLevel = authGate?.level ??
        (isBackgroundTrigger ? AccessLevel.locked : AccessLevel.basic);

    for (final tag in tags) {
      final sim = actionGate.simulate(tag);
      if (isBackgroundTrigger && sim.riskLevel != RiskLevel.safe) {
        // Disparo agendado só pode rodar ações sensíveis se a sessão ativa já estiver em sovereign (Biometria)
        // e nunca executa ações críticas silenciosamente.
        final allowedSilently = sim.riskLevel == RiskLevel.sensitive &&
            authGate != null &&
            currentLevel == AccessLevel.sovereign;
        if (!allowedSilently) {
          final reason =
              '🚫 Fluxo "${flow.name}" bloqueado pelo AuthGate: ação ${sim.actionCode} (${sim.riskLevel.name}) não pode executar silenciosamente sem sessão autorizada.';
          await _updateLastRun(
            flow,
            now: now ?? DateTime.now(),
            status: 'BLOCKED_AUTH_GATE',
          );
          return WorkflowExecutionResult(
            flowId: flow.id,
            flowName: flow.name,
            executed: false,
            blockedByAuthGate: true,
            logs: [reason],
            message: reason,
          );
        }
      } else if (authGate != null) {
        final decision = actionGate.evaluatePrivilege(sim, currentLevel);
        if (!decision.allowed) {
          final reason =
              '🚫 Fluxo "${flow.name}" bloqueado pelo AuthGate: ${decision.reason}';
          await _updateLastRun(
            flow,
            now: now ?? DateTime.now(),
            status: 'BLOCKED_AUTH_GATE',
          );
          return WorkflowExecutionResult(
            flowId: flow.id,
            flowName: flow.name,
            executed: false,
            blockedByAuthGate: true,
            logs: [reason],
            message: reason,
          );
        }
      }
    }

    final logs = await executor(
      flow.stepsPayload,
      isBackgroundTrigger: isBackgroundTrigger,
    );
    await _updateLastRun(
      flow,
      now: now ?? DateTime.now(),
      status: 'EXECUTED',
    );

    return WorkflowExecutionResult(
      flowId: flow.id,
      flowName: flow.name,
      executed: true,
      blockedByAuthGate: false,
      logs: logs,
      message:
          '⚙️ Fluxo "${flow.name}" executado (${logs.length} passo(s)): ${logs.join(' • ')}',
      completedSteps: tags.length,
      totalSteps: tags.length,
    );
  }

  /// Lê o checkpoint persistido de um fluxo pausado/interrompido (ou null se não houver).
  Future<WorkflowCheckpoint?> getCheckpoint(int flowId) async {
    final rows = await _db.query(
      'workflow_checkpoints',
      where: 'flow_id = ?',
      whereArgs: [flowId],
      limit: 1,
    );
    if (rows.isEmpty) return null;
    return WorkflowCheckpoint.fromRow(rows.first);
  }

  /// Remove o checkpoint de um fluxo (após conclusão ou cancelamento manual).
  Future<void> clearCheckpoint(int flowId) async {
    await _db.delete(
      'workflow_checkpoints',
      where: 'flow_id = ?',
      whereArgs: [flowId],
    );
  }

  Future<void> _saveCheckpoint({
    required int flowId,
    required int nextStepIndex,
    required List<String> completedSteps,
    required String status,
    required String pausedReason,
    required DateTime now,
  }) async {
    await _db.insert(
      'workflow_checkpoints',
      {
        'flow_id': flowId,
        'next_step_index': nextStepIndex,
        'completed_steps_json': jsonEncode(completedSteps),
        'status': status,
        'paused_reason': pausedReason,
        'updated_ms': now.millisecondsSinceEpoch,
      },
      conflictAlgorithm: ConflictAlgorithm.replace,
    );
  }

  /// Executa um fluxo etapa por etapa persistindo checkpoints no SQLite (Marco 2 — v1.7.0).
  ///
  /// - Se uma etapa retorna [ExecutionOutcome.uncertain] (ex.: Intent externo WhatsApp/Dial),
  ///   o fluxo **pausa** gravando o checkpoint na próxima etapa (`i + 1`) para que a retomada
  ///   nunca reexecute a ação já disparada.
  /// - Se uma etapa retorna [ExecutionOutcome.failed], o fluxo interrompe imediatamente.
  Future<WorkflowExecutionResult> runFlowWithCheckpoints(
    String nameOrId, {
    required WorkflowStepExecutor stepExecutor,
    AuthGate? authGate,
    bool isBackgroundTrigger = false,
    bool resumeFromCheckpoint = true,
    DateTime? now,
  }) async {
    final flow = await findFlow(nameOrId);
    if (flow == null) {
      throw ArgumentError('Fluxo "$nameOrId" não encontrado.');
    }
    final refNow = now ?? DateTime.now();
    final tags = extractActionTags(flow.stepsPayload);
    final currentLevel = authGate?.level ??
        (isBackgroundTrigger ? AccessLevel.locked : AccessLevel.basic);

    for (final tag in tags) {
      final sim = actionGate.simulate(tag);
      if (isBackgroundTrigger && sim.riskLevel != RiskLevel.safe) {
        final allowedSilently = sim.riskLevel == RiskLevel.sensitive &&
            authGate != null &&
            currentLevel == AccessLevel.sovereign;
        if (!allowedSilently) {
          final reason =
              '🚫 Fluxo "${flow.name}" bloqueado pelo AuthGate: ação ${sim.actionCode} (${sim.riskLevel.name}) não pode executar silenciosamente.';
          await _updateLastRun(flow, now: refNow, status: 'BLOCKED_AUTH_GATE');
          return WorkflowExecutionResult(
            flowId: flow.id,
            flowName: flow.name,
            executed: false,
            blockedByAuthGate: true,
            logs: [reason],
            message: reason,
            totalSteps: tags.length,
          );
        }
      } else if (authGate != null) {
        final decision = actionGate.evaluatePrivilege(sim, currentLevel);
        if (!decision.allowed) {
          final reason =
              '🚫 Fluxo "${flow.name}" bloqueado pelo AuthGate: ${decision.reason}';
          await _updateLastRun(flow, now: refNow, status: 'BLOCKED_AUTH_GATE');
          return WorkflowExecutionResult(
            flowId: flow.id,
            flowName: flow.name,
            executed: false,
            blockedByAuthGate: true,
            logs: [reason],
            message: reason,
            totalSteps: tags.length,
          );
        }
      }
    }

    final existing = resumeFromCheckpoint ? await getCheckpoint(flow.id) : null;
    final startIdx = (existing?.nextStepIndex ?? 0).clamp(0, tags.length);
    final completed = <String>[...(existing?.completedSteps ?? const [])];
    final logs = <String>[];

    for (var i = startIdx; i < tags.length; i++) {
      final tag = tags[i];
      final stepRes = await stepExecutor(
        tag,
        isBackgroundTrigger: isBackgroundTrigger,
      );
      logs.add(stepRes.log);

      if (stepRes.outcome == ExecutionOutcome.confirmed) {
        completed.add(tag);
        await _saveCheckpoint(
          flowId: flow.id,
          nextStepIndex: i + 1,
          completedSteps: completed,
          status: 'RUNNING',
          pausedReason: '',
          now: refNow,
        );
      } else if (stepRes.outcome == ExecutionOutcome.uncertain) {
        completed.add(tag);
        final reason =
            '⏸️ Fluxo "${flow.name}" pausado na etapa ${i + 1}/${tags.length} ($tag): efeito externo incerto. Confirme para retomar da etapa ${i + 2}.';
        await _saveCheckpoint(
          flowId: flow.id,
          nextStepIndex: i + 1,
          completedSteps: completed,
          status: 'PAUSED_UNCERTAIN',
          pausedReason: reason,
          now: refNow,
        );
        await _updateLastRun(flow, now: refNow, status: 'PAUSED_UNCERTAIN');
        return WorkflowExecutionResult(
          flowId: flow.id,
          flowName: flow.name,
          executed: false,
          blockedByAuthGate: false,
          pausedForConfirmation: true,
          completedSteps: completed.length,
          totalSteps: tags.length,
          logs: [...logs, reason],
          message: reason,
        );
      } else {
        final reason =
            '❌ Fluxo "${flow.name}" interrompido na etapa ${i + 1}/${tags.length} ($tag): falha na execução.';
        await _saveCheckpoint(
          flowId: flow.id,
          nextStepIndex: i,
          completedSteps: completed,
          status: 'FAILED',
          pausedReason: reason,
          now: refNow,
        );
        await _updateLastRun(flow, now: refNow, status: 'FAILED');
        return WorkflowExecutionResult(
          flowId: flow.id,
          flowName: flow.name,
          executed: false,
          blockedByAuthGate: false,
          completedSteps: completed.length,
          totalSteps: tags.length,
          logs: [...logs, reason],
          message: reason,
        );
      }
    }

    await clearCheckpoint(flow.id);
    await _updateLastRun(flow, now: refNow, status: 'EXECUTED');
    return WorkflowExecutionResult(
      flowId: flow.id,
      flowName: flow.name,
      executed: true,
      blockedByAuthGate: false,
      completedSteps: completed.length,
      totalSteps: tags.length,
      logs: logs,
      message:
          '⚙️ Fluxo "${flow.name}" concluído (${completed.length}/${tags.length} etapa(s)).',
    );
  }

  /// Verifica e executa fluxos cujo horário agendado (`nextRunMs`) já venceu.
  Future<List<WorkflowExecutionResult>> runDueFlows({
    required WorkflowActionsExecutor executor,
    AuthGate? authGate,
    DateTime? now,
  }) async {
    final current = now ?? DateTime.now();
    final nowMs = current.millisecondsSinceEpoch;
    final rows = await _db.query(
      'workflows',
      where: 'enabled = 1 AND next_run_ms IS NOT NULL AND next_run_ms <= ?',
      whereArgs: [nowMs],
      orderBy: 'next_run_ms ASC',
    );
    final results = <WorkflowExecutionResult>[];
    for (final row in rows) {
      final flow = WorkflowDefinition.fromRow(row);
      final res = await runFlow(
        '${flow.id}',
        executor: executor,
        authGate: authGate,
        isBackgroundTrigger: true,
        now: current,
      );
      results.add(res);
    }
    return results;
  }

  Future<void> _updateLastRun(
    WorkflowDefinition flow, {
    required DateTime now,
    required String status,
  }) async {
    int? nextMs;
    if (flow.intervalMinutes > 0) {
      nextMs = now
          .add(Duration(minutes: flow.intervalMinutes))
          .millisecondsSinceEpoch;
      await _scheduleNativeAlarm(
        flowId: flow.id,
        name: flow.name,
        triggerAtMs: nextMs,
        intervalMinutes: flow.intervalMinutes,
      );
    }
    await _db.update(
      'workflows',
      {
        'last_run_ms': now.millisecondsSinceEpoch,
        'last_status': status,
        'next_run_ms': nextMs,
      },
      where: 'id = ?',
      whereArgs: [flow.id],
    );
  }

  Future<void> _scheduleNativeAlarm({
    required int flowId,
    required String name,
    required int triggerAtMs,
    required int intervalMinutes,
  }) async {
    try {
      await _channel.invokeMethod<bool>('scheduleWorkflowAlarm', {
        'id': flowId,
        'name': name,
        'triggerAtMs': triggerAtMs,
        'intervalMinutes': intervalMinutes,
      });
    } catch (_) {}
  }

  /// Faz parse de especificações de agendamento de fluxo:
  /// - `"07:30"`, `"14h"`, `"14 horas"`, `"às 14h30"`, `"hoje às 14h"` -> único hoje/amanhã
  /// - `"amanhã às 14h"`, `"amanha 08:30"` -> único amanhã
  /// - `"diario 07:30"`, `"todo dia às 22h"`, `"todos os dias 08:00"` -> diário (1440m)
  /// - `"a cada 30m"` / `"every 2h"` -> periódico em minutos
  /// - `"daqui 10m"` / `"daqui a 20 minutos"` / `"in 20m"` -> único relativo
  /// - `"2026-11-23 08:00"` ou `"23/11/2026 08:00"` ou `"23/11 08:00"` -> único em data/hora fixa
  static ParsedScheduleSpec? parseScheduleSpec(
    String rawSpec, {
    DateTime? now,
  }) {
    final ref = now ?? DateTime.now();
    final clean = rawSpec.trim();
    if (clean.isEmpty) return null;

    // 1. Periódico: "a cada 30m", "a cada 2 horas", "every 15m", "intervalo 60m"
    final periodicMatch = RegExp(
      r'^(?:a\s+cada|cada|every|intervalo)\s+(\d+)\s*(m|min|minutos?|h|horas?)$',
      caseSensitive: false,
    ).firstMatch(clean);
    if (periodicMatch != null) {
      final val = int.parse(periodicMatch.group(1)!);
      final unit = periodicMatch.group(2)!.toLowerCase();
      final mins = unit.startsWith('h') ? val * 60 : val;
      if (mins > 0) {
        return ParsedScheduleSpec(
          label: 'a cada ${mins}m',
          nextRunAt: ref.add(Duration(minutes: mins)),
          intervalMinutes: mins,
        );
      }
    }

    // 2. Relativo único: "daqui 15m", "daqui a 20 minutos", "em 2 horas", "15m"
    // Nota: sem prefixo ("daqui"/"em"/"in"), apenas minutos ("15m", "15 min") são relativos;
    // "14h" / "14 horas" sem prefixo significa horário do dia (14:00).
    final relMatch = RegExp(
      r'^(?:(?:daqui(?:\s+a)?|em|in)\s+(\d+)\s*(m|min|minutos?|h|horas?)|(\d+)\s*(m|min|minutos?))$',
      caseSensitive: false,
    ).firstMatch(clean);
    if (relMatch != null) {
      final val = int.parse((relMatch.group(1) ?? relMatch.group(3))!);
      final unit = (relMatch.group(2) ?? relMatch.group(4))!.toLowerCase();
      final mins = unit.startsWith('h') ? val * 60 : val;
      if (mins > 0) {
        return ParsedScheduleSpec(
          label: 'daqui ${mins}m',
          nextRunAt: ref.add(Duration(minutes: mins)),
          intervalMinutes: 0,
        );
      }
    }

    // 3. Data/hora ISO: "YYYY-MM-DD HH:MM"
    final isoMatch = RegExp(
      r'^(\d{4})-(\d{1,2})-(\d{1,2})\s+(\d{1,2}):(\d{2})$',
    ).firstMatch(clean);
    if (isoMatch != null) {
      final y = int.parse(isoMatch.group(1)!);
      final m = int.parse(isoMatch.group(2)!);
      final d = int.parse(isoMatch.group(3)!);
      final hh = int.parse(isoMatch.group(4)!).clamp(0, 23);
      final mm = int.parse(isoMatch.group(5)!).clamp(0, 59);
      return ParsedScheduleSpec(
        label: clean,
        nextRunAt: DateTime(y, m, d, hh, mm),
        intervalMinutes: 0,
      );
    }

    // 4. Data/hora BR: "DD/MM/YYYY HH:MM" ou "DD/MM HH:MM" (aceita "14h" também)
    final brDateMatch = RegExp(
      r'^(\d{1,2})/(\d{1,2})(?:/(\d{4}))?\s+(?:[aà]s\s+)?(\d{1,2})(?:[:h](\d{2})|\s*h(?:oras?)?)?$',
      caseSensitive: false,
    ).firstMatch(clean);
    if (brDateMatch != null) {
      final d = int.parse(brDateMatch.group(1)!).clamp(1, 31);
      final m = int.parse(brDateMatch.group(2)!).clamp(1, 12);
      final explicitYear = brDateMatch.group(3);
      final y = explicitYear != null ? int.parse(explicitYear) : ref.year;
      final hh = int.parse(brDateMatch.group(4)!).clamp(0, 23);
      final mm = int.parse(brDateMatch.group(5) ?? '0').clamp(0, 59);
      var dt = DateTime(y, m, d, hh, mm);
      if (explicitYear == null && !dt.isAfter(ref)) {
        dt = DateTime(y + 1, m, d, hh, mm);
      }
      final hhStr = hh.toString().padLeft(2, '0');
      final mmStr = mm.toString().padLeft(2, '0');
      return ParsedScheduleSpec(
        label:
            '${d.toString().padLeft(2, '0')}/${m.toString().padLeft(2, '0')} $hhStr:$mmStr',
        nextRunAt: dt,
        intervalMinutes: 0,
      );
    }

    // 5. Horário natural em PT-BR:
    //    - diário: "diario 07:30", "todo dia às 14h", "todos os dias 22 horas", "diariamente 08:00"
    //    - relativo de dia: "amanhã às 14h", "hoje às 18 horas", "amanhã ao meio-dia"
    //    - simples: "07:30", "14h", "14 horas", "às 14 horas", "14h30", "meio-dia", "meia-noite"
    final naturalTimeMatch = RegExp(
      r'^(?:(di[aá]rio|daily|todo\s+dia|todos\s+os\s+dias|diariamente)|(amanh[aã]|hoje))?\s*(?:(?:para\s+)?(?:[aà]s|as|ao)\s+)?(?:(meio-?dia|meia-?noite)|(\d{1,2})(?:\s*[:h]\s*(\d{2})|\s*horas?(?:\s*(?:e\s*)?(\d{1,2})(?:\s*min(?:utos?)?)?)?|\s*h)?)$',
      caseSensitive: false,
    ).firstMatch(clean);
    if (naturalTimeMatch != null) {
      final recurringKw = naturalTimeMatch.group(1);
      final dayKw = naturalTimeMatch.group(2)?.toLowerCase();
      final namedHour = naturalTimeMatch.group(3)?.toLowerCase();
      final hourGroup = naturalTimeMatch.group(4);

      if (namedHour != null || hourGroup != null) {
        final isRecurring = recurringKw != null;
        late final int hh;
        late final int mm;
        if (namedHour != null) {
          hh = namedHour.contains('dia') ? 12 : 0;
          mm = 0;
        } else {
          final parsedH = int.parse(hourGroup!);
          if (parsedH > 23) return null;
          hh = parsedH;
          final minStr =
              naturalTimeMatch.group(5) ?? naturalTimeMatch.group(6) ?? '0';
          final parsedM = int.parse(minStr);
          if (parsedM > 59) return null;
          mm = parsedM;
        }

        var next = DateTime(ref.year, ref.month, ref.day, hh, mm);
        if (dayKw != null && dayKw.startsWith('amanh')) {
          next = next.add(const Duration(days: 1));
        } else if (!next.isAfter(ref)) {
          next = next.add(const Duration(days: 1));
        }

        final hhStr = hh.toString().padLeft(2, '0');
        final mmStr = mm.toString().padLeft(2, '0');
        final label = isRecurring
            ? 'diário $hhStr:$mmStr'
            : (dayKw != null && dayKw.startsWith('amanh'))
                ? 'amanhã $hhStr:$mmStr'
                : '$hhStr:$mmStr';
        return ParsedScheduleSpec(
          label: label,
          nextRunAt: next,
          intervalMinutes: isRecurring ? 1440 : 0,
        );
      }
    }

    return null;
  }

  /// Converte tags `[ACTION:...]` em uma descrição legível em português para a UI.
  static String describeStepsPayload(String stepsPayload) {
    final tags = extractActionTags(stepsPayload);
    if (tags.isEmpty) return stepsPayload;
    final parts = <String>[];
    for (final tag in tags) {
      final inner = tag.replaceAll(RegExp(r'^\[|\]$'), '');
      final body = inner.toUpperCase().startsWith('ACTION:')
          ? inner.substring('ACTION:'.length)
          : inner;
      final tokens = body.split(':');
      final op = tokens.first.toUpperCase().trim();
      final arg1 = tokens.length > 1 ? tokens[1].trim() : '';
      final label = switch (op) {
        'BLUETOOTH_OFF' => '🦷 Desligar Bluetooth',
        'BLUETOOTH_ON' => '🦷 Ligar Bluetooth',
        'BLUETOOTH_TOGGLE' => '🦷 Alternar Bluetooth',
        'TORCH_ON' => '🔦 Ligar lanterna',
        'TORCH_OFF' => '🔦 Desligar lanterna',
        'TORCH_TOGGLE' => '🔦 Alternar lanterna',
        'VOLUME_SET' => '🔊 Volume ${arg1.isEmpty ? '50' : arg1}%',
        'VOLUME_UP' => '🔊 Aumentar volume',
        'VOLUME_DOWN' => '🔉 Diminuir volume',
        'VOLUME_MUTE' => '🔇 Mutar mídia',
        'RINGER_SILENT' => '🔕 Modo silencioso',
        'RINGER_VIBRATE' => '📳 Modo vibrar',
        'RINGER_NORMAL' => '🔔 Som normal',
        'MEDIA_PAUSE' => '⏸️ Pausar mídia',
        'MEDIA_STOP' => '⏹️ Parar mídia',
        'MEDIA_PLAY' => '▶️ Tocar mídia',
        'MEDIA_PLAY_PAUSE' => '⏯️ Play/Pause mídia',
        'MEDIA_NEXT' => '⏭️ Próxima faixa',
        'MEDIA_PREVIOUS' => '⏮️ Faixa anterior',
        'OPEN_APP' => '📱 Abrir ${arg1.isEmpty ? 'app' : arg1}',
        'OPEN_CAMERA' => '📷 Abrir câmera',
        'OPEN_SETTINGS' => '⚙️ Abrir configurações (${arg1.isEmpty ? 'geral' : arg1})',
        'VIBRATE' => '📳 Vibrar celular',
        'SKILL' => '⚡ Skill $arg1',
        _ => op,
      };
      parts.add(label);
    }
    return parts.join(' • ');
  }

  /// Interpreta comandos naturais de agendamento de ação no aparelho, ex.:
  /// - `"às 14 horas desligue o bluetooth"`
  /// - `"desligar bluetooth às 14h"`
  /// - `"todo dia às 22h silencie o celular"`
  /// - `"daqui 20 minutos pause a música"`
  /// - `"às 23h desligue o bluetooth e silencie o celular"`
  static ParsedScheduledActionDraft? parseNaturalScheduledAction(
    String rawInput, {
    DateTime? now,
  }) {
    final ref = now ?? DateTime.now();
    var text = rawInput.trim();
    if (text.isEmpty) return null;

    // Não interfere com sintaxe explícita de fluxo ("criar fluxo nome | passos | horario")
    if (text.contains('|') ||
        RegExp(r'^(?:criar|novo)\s+fluxo\b', caseSensitive: false)
            .hasMatch(text)) {
      return null;
    }

    // Não interfere com lembretes, alarmes do relógio, timers ou compromissos de agenda
    if (RegExp(
      r'\b(?:lembrete|me\s+lembre|lembrar(?:-me)?|alarme|despertador|timer|temporizador|cron[oô]metro|reuni[aã]o|compromisso|consulta|evento|agenda)\b',
      caseSensitive: false,
    ).hasMatch(text)) {
      return null;
    }

    // Remove vocativos e cortesias iniciais
    text = text
        .replaceFirst(
          RegExp(
            r'^(?:(?:ei|ok|oi|ol[aá])\s+)?(?:ultron\s*[,\s]+)?(?:(?:por\s+favor|pfv|pode|poderia|quero\s+que|consegue|vai)\s+)*',
            caseSensitive: false,
          ),
          '',
        )
        .replaceFirst(
          RegExp(
            r'^(?:agendar|programe|programar|marcar)\s+(?:para\s+|pra\s+)?',
            caseSensitive: false,
          ),
          '',
        )
        .replaceAll(RegExp(r'[.!?;]+$'), '')
        .trim();
    if (text.isEmpty) return null;

    const timeExpr =
        r'(?:(?:(?:di[aá]rio|todo\s+dia|todos\s+os\s+dias|diariamente)\s+)?(?:(?:amanh[aã]|hoje)\s+)?(?:(?:para\s+)?(?:[aà]s|as|ao)\s+)?(?:meio-?dia|meia-?noite|\d{1,2}(?:\s*[:h]\s*\d{2}|\s*horas?(?:\s*(?:e\s*)?\d{1,2}(?:\s*min(?:utos?)?)?)?|\s*h))|(?:todo\s+dia|todos\s+os\s+dias|diariamente)\s+\d{1,2}(?::\d{2}|h\d{0,2}|\s*horas?)?|(?:daqui(?:\s+a)?|em)\s+\d+\s*(?:m|min|minutos?|h|horas?)|(?:a\s+cada|cada)\s+\d+\s*(?:m|min|minutos?|h|horas?))';

    String? rawSchedule;
    String? rawAction;

    // Padrão A: Tempo no início ("às 14 horas desligue o bluetooth", "todo dia às 22h, silencie o celular")
    final leadingTimeMatch = RegExp(
      '^($timeExpr)(?:\\s*,\\s*|\\s+)(.+)\$',
      caseSensitive: false,
    ).firstMatch(text);
    if (leadingTimeMatch != null) {
      final candidateTime = leadingTimeMatch.group(1)!.trim();
      final candidateAction = leadingTimeMatch.group(2)!.trim();
      if (_containsTimeCue(candidateTime) &&
          parseScheduleSpec(candidateTime, now: ref) != null) {
        rawSchedule = candidateTime;
        rawAction = candidateAction;
      }
    }

    // Padrão B: Tempo no final ("desligue o bluetooth às 14 horas", "silenciar celular todo dia às 23h")
    if (rawSchedule == null) {
      final trailingTimeMatch = RegExp(
        '^(.+?)(?:\\s*,\\s*|\\s+)($timeExpr)\$',
        caseSensitive: false,
      ).firstMatch(text);
      if (trailingTimeMatch != null) {
        final candidateAction = trailingTimeMatch.group(1)!.trim();
        final candidateTime = trailingTimeMatch.group(2)!.trim();
        if (_containsTimeCue(candidateTime) &&
            parseScheduleSpec(candidateTime, now: ref) != null) {
          rawSchedule = candidateTime;
          rawAction = candidateAction;
        }
      }
    }

    if (rawSchedule == null || rawAction == null) return null;

    final parsedSchedule = parseScheduleSpec(rawSchedule, now: ref);
    if (parsedSchedule == null) return null;

    var cleanAction = rawAction
        .replaceFirst(
          RegExp(
            r'^(?:por\s+favor|pfv|para|pra|que|voc[eê]|vc)\s+',
            caseSensitive: false,
          ),
          '',
        )
        .replaceFirst(
          RegExp(r'\s+(?:para\s+mim|pra\s+mim|por\s+favor|pfv)$',
              caseSensitive: false),
          '',
        )
        .trim();
    if (cleanAction.isEmpty) return null;

    // Permite compor ações com " e " (ex.: "desligue o bluetooth e silencie o celular")
    final clauses = cleanAction
        .split(RegExp(r'\s+e\s+(?:tamb[eé]m\s+)?|\s*,\s*', caseSensitive: false))
        .map((c) => c.trim())
        .where((c) => c.isNotEmpty)
        .toList();
    if (clauses.isEmpty) return null;

    final tags = <String>[];
    for (final clause in clauses) {
      final tag = _parseAtomicActionPhrase(clause);
      if (tag == null) {
        // Se alguma parte não for uma ação reconhecida, evita capturar conversa comum por engano.
        return null;
      }
      tags.add(tag);
    }

    final stepsPayload = tags.join(' ');
    final summary = describeStepsPayload(stepsPayload);
    final slugBase = _slugifyFlowName(clauses.first);
    final timeToken =
        '${parsedSchedule.nextRunAt.hour.toString().padLeft(2, '0')}h${parsedSchedule.nextRunAt.minute.toString().padLeft(2, '0')}';
    final flowName = '${slugBase}_$timeToken';

    return ParsedScheduledActionDraft(
      flowName: flowName,
      stepsPayload: stepsPayload,
      scheduleSpec: parsedSchedule.label,
      parsedSchedule: parsedSchedule,
      actionSummary: summary,
    );
  }

  static bool _containsTimeCue(String candidate) {
    final lower = candidate.toLowerCase();
    return RegExp(
      r'(?:\b(?:[aà]s|as|ao|daqui|em|todo|todos|diariamente|di[aá]rio|amanh[aã]|hoje|cada|horas?|min(?:utos?)?|meio-?dia|meia-?noite)\b|\d{1,2}\s*[:h])',
      caseSensitive: false,
    ).hasMatch(lower);
  }

  static String? _parseAtomicActionPhrase(String rawClause) {
    final lower = rawClause
        .trim()
        .toLowerCase()
        .replaceFirst(RegExp(r'^(?:por\s+favor|pfv|para|pra)\s+'), '')
        .trim();
    if (lower.isEmpty) return null;

    // Bluetooth
    if (RegExp(
      r'\b(?:deslig\w*|desativ\w*|fech\w*|par\w*)\b.*\bbluetooth\b|\bbluetooth\s+(?:off|deslig\w*|desativ\w*)\b',
    ).hasMatch(lower)) {
      return '[ACTION:BLUETOOTH_OFF]';
    }
    if (RegExp(
      r'\b(?:lig\w*|ativ\w*)\b.*\bbluetooth\b|\bbluetooth\s+(?:on|lig\w*|ativ\w*)\b',
    ).hasMatch(lower)) {
      return '[ACTION:BLUETOOTH_ON]';
    }
    if (RegExp(
      r'\b(?:altern\w*|troc\w*|mud\w*|toggle)\b.*\bbluetooth\b',
    ).hasMatch(lower)) {
      return '[ACTION:BLUETOOTH_TOGGLE]';
    }

    // Lanterna / Flash
    if (RegExp(
      r'\b(?:deslig\w*|apag\w*|desativ\w*)\b.*\b(?:lanterna|flash)\b|\b(?:lanterna|flash)\s+(?:off|deslig\w*|apag\w*)\b',
    ).hasMatch(lower)) {
      return '[ACTION:TORCH_OFF]';
    }
    if (RegExp(
      r'\b(?:lig\w*|acend\w*|ativ\w*)\b.*\b(?:lanterna|flash)\b|\b(?:lanterna|flash)\s+(?:on|lig\w*|acesa)\b',
    ).hasMatch(lower)) {
      return '[ACTION:TORCH_ON]';
    }
    if (RegExp(r'\b(?:altern\w*)\b.*\b(?:lanterna|flash)\b').hasMatch(lower)) {
      return '[ACTION:TORCH_TOGGLE]';
    }

    // Modo de toque / Silenciar celular
    if (RegExp(
      r'\b(?:silenci\w*|modo\s+silencioso|coloc\w*\s+no\s+silencioso|deix\w*\s+(?:no\s+)?silencioso)\b',
    ).hasMatch(lower)) {
      return '[ACTION:RINGER_SILENT]';
    }
    if (RegExp(
      r'\b(?:modo\s+vibrar|coloc\w*\s+(?:para\s+|no\s+)?vibrar|deix\w*\s+no\s+vibrar)\b',
    ).hasMatch(lower)) {
      return '[ACTION:RINGER_VIBRATE]';
    }
    if (RegExp(
      r'\b(?:modo\s+normal|som\s+normal|tir\w*\s+do\s+silencioso|ativ\w*\s+(?:o\s+)?toque)\b',
    ).hasMatch(lower)) {
      return '[ACTION:RINGER_NORMAL]';
    }

    // Volume
    final volMatch = RegExp(
      r'\bvolume\s*(?:em|para|a|no)?\s*(\d{1,3})\s*%?',
    ).firstMatch(lower);
    if (volMatch != null) {
      final level = int.parse(volMatch.group(1)!).clamp(0, 100);
      return '[ACTION:VOLUME_SET:$level]';
    }
    if (RegExp(
      r'\b(?:mutar|tirar\s+o\s+som|zerar\s+(?:o\s+)?volume)\b',
    ).hasMatch(lower)) {
      return '[ACTION:VOLUME_MUTE]';
    }
    if (RegExp(
      r'\b(?:aument\w*|sub\w*)\s+(?:o\s+)?volume\b',
    ).hasMatch(lower)) {
      return '[ACTION:VOLUME_UP]';
    }
    if (RegExp(
      r'\b(?:diminu\w*|abaix\w*|baix\w*|reduz\w*)\s+(?:o\s+)?volume\b',
    ).hasMatch(lower)) {
      return '[ACTION:VOLUME_DOWN]';
    }

    // Mídia
    if (RegExp(
      r'\b(?:paus\w*)\s+(?:a\s+)?(?:m[uú]sica|m[ií]dia|reprodu[cç][aã]o|spotify|player)\b',
    ).hasMatch(lower)) {
      return '[ACTION:MEDIA_PAUSE]';
    }
    if (RegExp(
      r'\b(?:par\w*)\s+(?:a\s+)?(?:m[uú]sica|m[ií]dia|reprodu[cç][aã]o)\b',
    ).hasMatch(lower)) {
      return '[ACTION:MEDIA_STOP]';
    }
    if (RegExp(
      r'\b(?:toc\w*|reproduz\w*|retom\w*|continu\w*)\s+(?:a\s+)?(?:m[uú]sica|m[ií]dia|spotify)\b',
    ).hasMatch(lower)) {
      return '[ACTION:MEDIA_PLAY]';
    }
    if (RegExp(r'\bpr[oó]xima\s+(?:m[uú]sica|faixa)\b').hasMatch(lower)) {
      return '[ACTION:MEDIA_NEXT]';
    }

    // Vibração
    if (RegExp(r'\bvibr(?:ar|e|a)\b').hasMatch(lower)) {
      return '[ACTION:VIBRATE]';
    }

    // Configurações
    final settingsMatch = RegExp(
      r'\babr(?:ir|a)\s+(?:as?\s+)?configura[cç][oõ]es(?:\s+(?:de|do|da))?\s+(wi-?fi|bluetooth|tela|brilho|som|bateria)\b',
    ).firstMatch(lower);
    if (settingsMatch != null) {
      final rawTarget = settingsMatch.group(1)!;
      final target = switch (rawTarget) {
        'wi-fi' || 'wifi' => 'wifi',
        'tela' || 'brilho' => 'display',
        'som' => 'sound',
        'bateria' => 'battery',
        _ => rawTarget,
      };
      return '[ACTION:OPEN_SETTINGS:$target]';
    }

    // Skill
    final skillMatch = RegExp(
      r'^(?:rodar|executar|ativar)\s+skill\s+([a-z0-9_\-]+)$',
    ).firstMatch(lower);
    if (skillMatch != null) {
      return '[ACTION:SKILL:${skillMatch.group(1)!}]';
    }

    // Abrir aplicativo ("abrir spotify", "abra o whatsapp")
    final openAppMatch = RegExp(
      r'^abr(?:ir|a)\s+(?:o\s+|a\s+|app\s+)?([a-z0-9._\-\s]{2,25})$',
    ).firstMatch(lower);
    if (openAppMatch != null) {
      final app = openAppMatch.group(1)!.trim();
      if (app.isNotEmpty) {
        return '[ACTION:OPEN_APP:$app]';
      }
    }

    return null;
  }

  static String _slugifyFlowName(String raw) {
    const accented = 'áàâãäéèêëíìîïóòôõöúùûüçñ';
    const plain = 'aaaaaeeeeiiiiooooouuuucn';
    final buf = StringBuffer();
    final lower = raw.trim().toLowerCase();
    for (var i = 0; i < lower.length; i++) {
      final ch = lower[i];
      final idx = accented.indexOf(ch);
      buf.write(idx >= 0 ? plain[idx] : ch);
    }
    final cleaned = buf
        .toString()
        .replaceAll(RegExp(r'[^a-z0-9]+'), '_')
        .replaceAll(RegExp(r'^_+|_+$'), '');
    if (cleaned.isEmpty) return 'acao';
    return cleaned.length > 28 ? cleaned.substring(0, 28) : cleaned;
  }

  Future<void> close() async {
    if (_db.isOpen) {
      await _db.close();
    }
    if (identical(_sharedInstance, this)) {
      _sharedInstance = null;
    }
  }
}
