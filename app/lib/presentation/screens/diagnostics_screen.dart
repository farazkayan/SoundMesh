import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'package:soundmesh/application/providers/receive_provider.dart';
import 'package:soundmesh/application/providers/room_lifecycle_provider.dart';
import 'package:soundmesh/application/providers/sync_provider.dart';
import 'package:soundmesh/application/room/room_lifecycle.dart';
import 'package:soundmesh/presentation/components/index.dart';

/// Live measurements from the native engine, for checking sync on real phones.
class RoomDiagnosticsScreen extends ConsumerWidget {
  const RoomDiagnosticsScreen({super.key});

  static String _ms(double? value) => value == null ? '—' : '${value.toStringAsFixed(1)} ms';

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final sync = ref.watch(syncStatusProvider);
    final room = ref.watch(roomLifecycleProvider);
    final stats = ref.watch(receiveStateProvider).stats;
    final isHost = room.role == RoomRole.host;

    return Scaffold(
      backgroundColor: TSXColors.background,
      appBar: AppBar(
        backgroundColor: TSXColors.background,
        foregroundColor: TSXColors.primaryText,
        elevation: 0,
        title: Text('Diagnostics', style: TSXTypography.headlineMedium),
      ),
      body: SafeArea(
        child: Center(
          child: ConstrainedBox(
            constraints: const BoxConstraints(maxWidth: 720),
            child: ListView(
              padding: const EdgeInsets.all(20),
              children: [
                _Section('Playback', [
                  ('State', sync.state.wireValue.toLowerCase()),
                  ('Distance from shared time', _ms(sync.playoutErrorMs)),
                ]),
                if (!isHost)
                  _Section('Clock', [
                    ('Round trip to host', _ms(sync.rttMs)),
                    ('Uncertainty', _ms(sync.uncertaintyMs)),
                    ('Measurements', '${sync.sampleCount}'),
                  ]),
                if (!isHost)
                  _Section('Received audio', [
                    ('Buffered', stats == null ? '—' : '${stats.bufferDepthMs} ms'),
                    ('Packets', stats == null ? '—' : '${stats.packetsReceived}'),
                    ('Lost', stats == null ? '—' : '${(stats.lossRate * 100).toStringAsFixed(1)} %'),
                  ]),
                _Section('Room', [
                  ('This phone', isHost ? 'Host' : 'Participant'),
                  ('Phones in room', '${room.members.length}'),
                ]),
              ],
            ),
          ),
        ),
      ),
    );
  }
}

class _Section extends StatelessWidget {
  const _Section(this.title, this.rows);

  final String title;
  final List<(String, String)> rows;

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: const EdgeInsets.only(bottom: 24),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(title, style: TSXTypography.labelLarge.copyWith(color: TSXColors.primaryText)),
          const SizedBox(height: 8),
          for (final (label, value) in rows)
            Padding(
              padding: const EdgeInsets.symmetric(vertical: 8),
              child: Row(
                children: [
                  Expanded(
                    child: Text(label, style: TSXTypography.bodyMedium.copyWith(color: TSXColors.secondaryText)),
                  ),
                  const SizedBox(width: 12),
                  Text(value, style: TSXTypography.bodyMedium.copyWith(color: TSXColors.primaryText)),
                ],
              ),
            ),
        ],
      ),
    );
  }
}
