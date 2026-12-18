# Play Games Services v2 is an optional (compileOnly) dependency: apps that do
# not use PlayerIdentity.PlayGames don't have it, and R8 must not fail on the
# references in PlayGamesIdentitySource (never loaded in that case).
-dontwarn com.google.android.gms.games.**
