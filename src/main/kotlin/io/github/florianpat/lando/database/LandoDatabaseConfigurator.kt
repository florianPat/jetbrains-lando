package io.github.florianpat.lando.database

import com.intellij.database.dataSource.DatabaseDriverManager
import com.intellij.database.dataSource.LocalDataSource
import com.intellij.database.dataSource.LocalDataSourceManager
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.project.Project
import io.github.florianpat.lando.LandoIdeConfigurator
import io.github.florianpat.lando.core.DatabaseEndpoint
import io.github.florianpat.lando.core.DatabaseKind
import io.github.florianpat.lando.core.LandoProjectInfo

/** Creates or updates one data source per database the app publishes to the host */
class LandoDatabaseConfigurator : LandoIdeConfigurator {
    override fun configure(project: Project, info: LandoProjectInfo, indicator: ProgressIndicator): List<String> {
        if (info.databases.isEmpty()) {
            return listOf("No data source: no database service publishes a port to the host")
        }
        indicator.text = "Configuring data sources"
        val lines = mutableListOf<String>()
        ApplicationManager.getApplication().invokeAndWait {
            val manager = LocalDataSourceManager.getInstance(project)
            for (db in info.databases) {
                val name = "Lando: ${info.appName} ${db.service}"
                val existing = manager.dataSources.firstOrNull { it.name == name }
                val dataSource = existing ?: manager.createEmpty()
                apply(dataSource, name, db)
                if (existing == null) manager.addDataSource(dataSource) else manager.fireDataSourceUpdated(dataSource)
                lines += "Data source \"$name\" (${db.kind.name.lowercase()} on ${db.host}:${db.port})"
            }
        }
        return lines
    }

    private fun apply(dataSource: LocalDataSource, name: String, db: DatabaseEndpoint) {
        val drivers = DatabaseDriverManager.getInstance()
        val (scheme, driver) = when (db.kind) {
            DatabaseKind.MARIADB -> "mariadb" to drivers.getDriver("mariadb")
            DatabaseKind.POSTGRESQL -> "postgresql" to drivers.getDriver("postgresql")
            DatabaseKind.MYSQL -> "mysql" to drivers.getDriver("mysql.8")
        }
        dataSource.name = name
        dataSource.comment = "Managed by the Lando plugin"
        dataSource.databaseDriver = driver
        dataSource.url = "jdbc:$scheme://${db.host}:${db.port}/${db.database.orEmpty()}"
        dataSource.username = db.user.orEmpty()
        dataSource.passwordStorage = LocalDataSource.Storage.PERSIST
        // Lando's local credentials are not secret; keeping them in the URL is what lets the data source connect without a prompt.
        if (db.password != null) dataSource.url += "?password=${java.net.URLEncoder.encode(db.password, Charsets.UTF_8)}"
        dataSource.isAutoSynchronize = true
    }
}
