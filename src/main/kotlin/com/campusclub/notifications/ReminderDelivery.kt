package com.campusclub.notifications

import com.campusclub.data.ReminderRepository
import io.ktor.server.application.Application
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal fun Application.startReminderDelivery(reminders: ReminderRepository) {
    launch(Dispatchers.IO) {
        while (isActive) {
            try {
                reminders.deliverDue()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                environment.log.warn("Could not process activity reminders: ${error.javaClass.simpleName}")
            }
            delay(5_000)
        }
    }
}
