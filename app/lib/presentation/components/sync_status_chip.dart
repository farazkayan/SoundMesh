import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'package:soundmesh/application/providers/receive_provider.dart';
import 'package:soundmesh/application/providers/sync_provider.dart';
import 'package:soundmesh/application/synchronization/sync_state.dart';
import 'package:soundmesh/core/router/app_router.dart';
import 'package:soundmesh/presentation/components/tsx_visual_tokens.dart';

/// Says in plain words whether this phone is in time with the room, using what
/// the native engine measured. Tapping opens the detailed numbers.
class SyncStatusChip extends ConsumerWidget {
  const SyncStatusChip({super.key, required this.isHost});

  final bool isHost;

  @visibleForTesting
  static (String, Color) describe(SyncStatus sync, {required bool isHost, required bool receiving}) {
    if (isHost) {
      return switch (sync.state) {
        SyncState.synchronized => ('This phone is in sync', TSXColors.accent),
        SyncState.degraded => ('This phone plays slightly ahead', TSXColors.warning),
        _ => ('Lining up this phone…', TSXColors.secondaryText),
      };
    }
    if (!receiving) return ('Waiting for the host to share audio', TSXColors.secondaryText);
    if (sync.playoutErrorMs == null) return ('Getting in sync…', TSXColors.secondaryText);
    if (sync.state == SyncState.degraded) return ('Playing on a weak connection', TSXColors.warning);
    return ('Playing in sync', TSXColors.accent);
  }

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final receiving = ref.watch(
      receiveStateProvider.select((s) => s.state == ReceiveUiState.receiving),
    );
    final (label, color) = describe(ref.watch(syncStatusProvider), isHost: isHost, receiving: receiving);

    return Material(
      color: TSXColors.surface,
      borderRadius: BorderRadius.circular(16),
      child: InkWell(
        borderRadius: BorderRadius.circular(16),
        onTap: () => Navigator.pushNamed(context, AppRouter.diagnostics),
        child: Container(
          constraints: const BoxConstraints(minHeight: 48),
          padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 12),
          decoration: BoxDecoration(
            borderRadius: BorderRadius.circular(16),
            border: Border.all(color: TSXColors.surfaceBorder),
          ),
          child: Row(
            children: [
              Icon(Icons.circle, size: 10, color: color),
              const SizedBox(width: 12),
              Expanded(
                child: Text(
                  label,
                  style: TSXTypography.labelMedium.copyWith(color: TSXColors.primaryText),
                ),
              ),
              Icon(Icons.chevron_right, size: 20, color: TSXColors.secondaryText),
            ],
          ),
        ),
      ),
    );
  }
}
