# hql

Run the unit tests with JDK 21:

```sh
./gradlew unitTest --no-daemon --console=plain
```

GitHub Actions runs this command on pushes and pull requests. The unit tests use
the committed heap fixtures. Tests in `org.hql.polygon`, which generate live
heap dumps, are excluded from `unitTest`; run `./gradlew test` for the full suite.
JUnit XML and HTML reports are available in the `test-reports` workflow artifact,
including when tests fail.
