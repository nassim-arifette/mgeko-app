# R8 keep rules for the release build.
# Capacitor and WorkManager ship their own consumer rules; the rules below cover this app's classes,
# which are only reached by reflection.

# Capacitor plugin: instantiated by class, methods found through @PluginMethod / @PermissionCallback.
-keep class app.mgeko.reader.UpdatesPlugin { *; }

# WorkManager stores the worker class name and creates it through its (Context, WorkerParameters) constructor.
-keep class app.mgeko.reader.UpdateWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keepnames class app.mgeko.reader.UpdateWorker

# Readable stack traces.
-keepattributes SourceFile,LineNumberTable

# WorkManager's Room database implementation is created by name (WorkDatabase_Impl).
-keep class * extends androidx.room.RoomDatabase { <init>(); }
