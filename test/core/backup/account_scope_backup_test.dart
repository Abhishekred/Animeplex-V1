import 'dart:io';
import 'package:flutter_test/flutter_test.dart';
import 'package:hive/hive.dart';
import 'package:watch_app/core/backup/settings_backup.dart';

void main() {
  test('profile metadata from another account is never exported or restored', () async {
    final dir = await Directory.systemTemp.createTemp('account_scope');
    Hive.init(dir.path);
    final box = await Hive.openBox('viewer_profiles');
    addTearDown(() async {await Hive.close();await dir.delete(recursive:true);});
    await box.put('profiles:account-a', ['private A']);
    await box.put('profiles:account-b', ['private B']);
    final codec=SettingsBackup(profileOwner:()=> 'account-b');
    expect(codec.build()['viewer_profiles'], {'profiles:account-b':['private B']});
    await codec.merge({'viewer_profiles': {'profiles:account-a':['overwrite A'], 'profiles:account-b':['new B']}});
    expect(box.get('profiles:account-a'), ['private A']);
    expect(box.get('profiles:account-b'), ['new B']);
  });
}
