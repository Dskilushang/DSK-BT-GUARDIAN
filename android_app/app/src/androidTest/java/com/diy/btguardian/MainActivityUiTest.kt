package com.diy.btguardian

import android.Manifest
import android.widget.SeekBar
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.replaceText
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isChecked
import androidx.test.espresso.matcher.ViewMatchers.isNotChecked
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * Tests d'interface de [MainActivity] (sans boîtier BLE réel).
 *
 * Ils vérifient l'état initial conforme au cahier des charges (volume 10/50,
 * verrouillage actif, relais coupé) et les garde-fous : PIN invalide, boîtier
 * non connecté, commandes refusées sans authentification.
 */
@RunWith(AndroidJUnit4::class)
class MainActivityUiTest {

    private val permissions = GrantPermissionRule.grant(
        Manifest.permission.BLUETOOTH_SCAN,
        Manifest.permission.BLUETOOTH_CONNECT,
        Manifest.permission.ACCESS_FINE_LOCATION,
    )
    private val activityRule = ActivityScenarioRule(MainActivity::class.java)

    // Les permissions doivent être accordées avant le lancement de l'activité.
    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(permissions).around(activityRule)

    @Test
    fun etatInitialConformeAuCahierDesCharges() {
        onView(withId(R.id.tvStatus)).check(matches(withText("Statut : Déconnecté")))
        onView(withId(R.id.tvVolumeLabel)).check(matches(withText("Calibrage Volume : 10 / 50")))
        onView(withId(R.id.switchLock)).check(matches(isChecked()))
        onView(withId(R.id.switchPower)).check(matches(isNotChecked()))
    }

    @Test
    fun pinInvalideEstRefuse() {
        onView(withId(R.id.etPin)).perform(replaceText("12ab"))
        onView(withId(R.id.btnAuth)).perform(click())
        onView(withId(R.id.tvStatus))
            .check(matches(withText("Code PIN invalide : 6 chiffres requis.")))
    }

    @Test
    fun pinValideSansBoitierDemandeLeBalayage() {
        onView(withId(R.id.etPin)).perform(replaceText("123456"))
        onView(withId(R.id.btnAuth)).perform(click())
        onView(withId(R.id.tvStatus))
            .check(matches(withText("Boîtier non connecté. Lancez le balayage.")))
    }

    @Test
    fun changerLeLibelleDuVolumeAvecLeCurseur() {
        activityRule.scenario.onActivity { activity ->
            activity.findViewById<SeekBar>(R.id.seekVolume).progress = 30
        }
        onView(withId(R.id.tvVolumeLabel)).check(matches(withText("Calibrage Volume : 30 / 50")))
    }

    @Test
    fun commandeVerrouillageRefuseeSansAuthentification() {
        onView(withId(R.id.switchLock)).perform(click())
        onView(withId(R.id.tvStatus))
            .check(matches(withText("Erreur : Veuillez saisir le code PIN administrateur")))
    }

    @Test
    fun relanceDuBalayageAfficheLeStatut() {
        onView(withId(R.id.btnScanSpeaker)).perform(click())
        onView(withId(R.id.tvStatus))
            .check(matches(withText("Relance du balayage de l'enceinte (20 m)…")))
    }
}
