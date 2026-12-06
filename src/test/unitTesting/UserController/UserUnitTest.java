package UserController;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class UserUnitTest {
    @TempDir Path directory;

    @Test // row 1: registration, cleaned fields, duplicate and invalid input
    void register_validAndInvalidDetails_savesOnlyValidResidents() {
        UserController controller = controller();
        UserProfile profile = controller.register(" alice ", " Alice Tan ", GroupType.CHILDREN,
                Arrays.asList(" KL ", "KL", "", null, "PJ"));
        assertAll(() -> assertEquals("alice", profile.username()), () -> assertEquals("Alice Tan", profile.fullName()),
                () -> assertEquals(UserRole.RESIDENT, profile.role()), () -> assertTrue(profile.active()),
                () -> assertEquals(List.of("KL", "PJ"), profile.districts()));
        assertThrows(UserService.UserRequestException.class,
                () -> controller.register("ALICE", "Other", GroupType.ELDERLY, null));
        for (String username : Arrays.asList(null, "", "ab", "a b", "a".repeat(31))) {
            assertThrows(UserService.UserRequestException.class,
                    () -> controller.register(username, "Alice", GroupType.CHILDREN, null));
        }
        assertThrows(UserService.UserRequestException.class, () -> controller.register("bob", " ", GroupType.CHILDREN, null));
        assertThrows(UserService.UserRequestException.class, () -> controller.register("bob", "Bob", null, null));
        assertEquals(profile, repository().findById(profile.id()).orElseThrow());
        assertEquals(1, repository().findAll().size());
    }

    @Test // row 2: sign in, session state, sign out and rejected sign-ins
    void logIn_knownUnknownAndInactiveAccounts_managesSession() {
        UserController controller = controller();
        UserProfile profile = controller.register("alice", "Alice", GroupType.CHILDREN, null);
        assertEquals(profile, controller.logIn(" ALICE "));
        assertEquals(profile, controller.currentUser());
        assertTrue(controller.isLoggedIn());
        assertFalse(controller.isAdministrator());
        controller.logOut();
        assertFalse(controller.isLoggedIn());
        assertNull(controller.currentUser());
        assertNull(controller.reloadSession());
        new UserService(repository()).setActive(profile.id(), false);
        for (String username : Arrays.asList(null, " ", "missing", "alice")) {
            assertThrows(UserService.UserRequestException.class, () -> controller.logIn(username));
        }
        assertFalse(controller.isLoggedIn());
    }

    @Test // row 3: profile edit, persisted data, session reload and validation
    void updateProfile_signedInUser_updatesStoredProfileAndSession() {
        UserController controller = administrator();
        String id = controller.currentUser().id();
        UserProfile updated = controller.updateProfile(" New Name ", GroupType.ELDERLY, List.of("PJ", "PJ"));
        assertAll(() -> assertEquals(id, updated.id()), () -> assertEquals("admin", updated.username()),
                () -> assertEquals("New Name", updated.fullName()), () -> assertEquals(UserRole.ADMINISTRATOR, updated.role()),
                () -> assertEquals(List.of("PJ"), updated.districts()), () -> assertEquals(updated, controller.currentUser()));
        assertEquals(updated, repository().findById(id).orElseThrow());
        UserProfile external = new UserService(repository()).updateProfile(id, "Edited", GroupType.CHILDREN, null);
        assertEquals(external, controller.reloadSession());
        assertThrows(UserService.UserRequestException.class, () -> controller.updateProfile(" ", GroupType.CHILDREN, null));
        assertThrows(UserService.UserRequestException.class, () -> controller.updateProfile("Name", null, null));
        controller.logOut();
        assertThrows(UserService.UserRequestException.class, () -> controller.updateProfile("Name", GroupType.CHILDREN, null));
    }

    @Test // row 4: administrator list, role, activation, deletion and self-protection
    void administration_authorizedAccount_managesOthersAndPreventsSelfLockout() {
        UserController controller = administrator();
        String adminId = controller.currentUser().id();
        UserProfile resident = controller.register("alice", "Alice", GroupType.CHILDREN, null);
        assertTrue(controller.isAdministrator());
        assertEquals(2, controller.listAccounts().size());
        assertEquals(directory.resolve("users.json"), controller.profileFile());
        assertEquals(UserRole.ENVIRONMENT_OFFICER, controller.changeRole(resident.id(), UserRole.ENVIRONMENT_OFFICER).role());
        controller.setUserActive(resident.id(), false);
        assertThrows(UserService.UserRequestException.class, () -> new UserController(repository()).logIn("alice"));
        assertTrue(controller.setUserActive(resident.id(), true).active());
        assertEquals(resident.id(), new UserController(repository()).logIn("alice").id());
        assertThrows(UserService.UserRequestException.class, () -> controller.changeRole(adminId, UserRole.RESIDENT));
        assertThrows(UserService.UserRequestException.class, () -> controller.setUserActive(adminId, false));
        assertThrows(UserService.UserRequestException.class, () -> controller.deleteAccount(adminId));
        controller.deleteAccount(resident.id());
        assertEquals(1, controller.listAccounts().size());
        assertThrows(UserService.UserRequestException.class, () -> controller.deleteAccount("missing"));
    }

    @Test // row 5: no session, resident and officer cannot use administrator functions
    void administration_unauthorizedAccounts_rejectsProtectedActions() {
        UserController controller = controller();
        assertThrows(UserService.UserRequestException.class, controller::listAccounts);
        assertThrows(UserService.UserRequestException.class, () -> controller.changeRole("U001", UserRole.ADMINISTRATOR));
        assertThrows(UserService.UserRequestException.class, () -> controller.setUserActive("U001", false));
        assertThrows(UserService.UserRequestException.class, () -> controller.deleteAccount("U001"));
        for (UserRole role : List.of(UserRole.RESIDENT, UserRole.ENVIRONMENT_OFFICER)) {
            repository().save(new UserProfile("U001", "alice", "Alice", role, GroupType.CHILDREN, true, List.of()));
            controller.logIn("alice");
            assertThrows(UserService.UserRequestException.class, controller::listAccounts);
            assertThrows(UserService.UserRequestException.class, () -> controller.changeRole("U001", UserRole.ADMINISTRATOR));
            assertThrows(UserService.UserRequestException.class, () -> controller.setUserActive("U001", false));
            assertThrows(UserService.UserRequestException.class, () -> controller.deleteAccount("U001"));
            controller.logOut();
        }
        assertEquals(1, repository().findAll().size());
    }

    private ProfileRepository repository() { return new ProfileRepository(directory.resolve("users.json")); }
    private UserController controller() { return new UserController(repository()); }
    private UserController administrator() {
        repository().save(new UserProfile("U001", "admin", "Administrator", UserRole.ADMINISTRATOR,
                GroupType.GENERAL_PUBLIC, true, List.of()));
        UserController controller = controller();
        controller.logIn("admin");
        return controller;
    }
}
