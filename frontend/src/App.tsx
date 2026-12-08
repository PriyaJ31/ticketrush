import { Link, Route, Routes } from "react-router";
import { useAuth } from "./auth/AuthContext";
import { BookingsPage } from "./pages/BookingsPage";
import { EventsPage } from "./pages/EventsPage";
import { LoginPage } from "./pages/LoginPage";
import { SeatMapPage } from "./pages/SeatMapPage";

export function App() {
  const { session, logout } = useAuth();
  return (
    <div className="mx-auto max-w-5xl px-4 pb-12">
      <header className="flex items-center justify-between border-b border-slate-800 py-4">
        <Link to="/" className="text-xl font-bold text-emerald-400">
          TicketRush
        </Link>
        <nav className="flex items-center gap-4 text-sm">
          <Link to="/">Events</Link>
          {session ? (
            <>
              <Link to="/bookings">My bookings</Link>
              <span className="hidden text-slate-400 sm:inline">{session.user.fullName}</span>
              <button type="button" onClick={logout} className="text-slate-400 hover:text-slate-100">
                Log out
              </button>
            </>
          ) : (
            <Link to="/login">Log in</Link>
          )}
        </nav>
      </header>
      <main className="pt-6">
        <Routes>
          <Route path="/" element={<EventsPage />} />
          <Route path="/events/:eventId" element={<SeatMapPage />} />
          <Route path="/login" element={<LoginPage />} />
          <Route path="/bookings" element={<BookingsPage />} />
          <Route path="*" element={<p>Page not found.</p>} />
        </Routes>
      </main>
    </div>
  );
}
