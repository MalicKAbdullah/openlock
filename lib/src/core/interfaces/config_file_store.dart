import 'dart:io';
import 'dart:typed_data';

import 'package:path_provider/path_provider.dart';

/// Abstraction over the encrypted-config file on disk so the config repository
/// is testable with an in-memory fake.
abstract interface class IConfigFileStore {
  Future<Uint8List?> read();

  /// Replaces the file as a whole: an interrupted write leaves the old one.
  Future<void> write(Uint8List bytes);

  Future<void> delete();
}

/// Stores the encrypted config blob in the app's private documents directory.
final class DocumentsConfigFileStore implements IConfigFileStore {
  const DocumentsConfigFileStore({
    Future<Directory> Function() directory = getApplicationDocumentsDirectory,
  }) : _directory = directory;

  final Future<Directory> Function() _directory;

  static const String _fileName = 'openlock_config.bin';

  Future<File> _file() async => File('${(await _directory()).path}/$_fileName');

  @override
  Future<Uint8List?> read() async {
    final file = await _file();
    if (!file.existsSync()) return null;
    return file.readAsBytes();
  }

  @override
  Future<void> write(Uint8List bytes) async {
    final file = await _file();
    final partial = File('${file.path}.part');
    await partial.writeAsBytes(bytes, flush: true);
    await partial.rename(file.path);
  }

  @override
  Future<void> delete() async {
    final file = await _file();
    if (file.existsSync()) await file.delete();
  }
}
