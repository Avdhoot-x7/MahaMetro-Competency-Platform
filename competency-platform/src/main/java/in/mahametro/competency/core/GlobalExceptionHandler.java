package in.mahametro.competency.core;

import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import in.mahametro.competency.questions.WorkflowException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.ui.Model;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.security.Principal;
import java.util.Locale;

/**
 * Global Exception Handler preventing unhandled stack trace crashes.
 * Preserves semantic HTTP statuses (400/401/403/404/405/500) and renders the
 * branded Maha Metro error template.
 */
@ControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private final EmployeeRepository employees;
    private final GlobalNavModelAdvice globalNavModelAdvice;

    public GlobalExceptionHandler(EmployeeRepository employees, GlobalNavModelAdvice globalNavModelAdvice) {
        this.employees = employees;
        this.globalNavModelAdvice = globalNavModelAdvice;
    }

    @ExceptionHandler(NoResourceFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public String handleNotFound(NoResourceFoundException ex, HttpServletRequest request, Principal principal, Model model) {
        log.debug("Resource not found on path '{}'", request.getRequestURI());
        populateModel(404, request.getRequestURI(), "The requested page or resource was not found.", principal, model);
        return "error";
    }

    @ExceptionHandler(ResponseStatusException.class)
    public String handleResponseStatus(ResponseStatusException ex, HttpServletRequest request, HttpServletResponse response, Principal principal, Model model) {
        int code = ex.getStatusCode().value();
        response.setStatus(code);
        String msg = (ex.getReason() != null && !ex.getReason().isBlank()) ? ex.getReason() : "Request could not be completed (" + code + ").";
        log.debug("ResponseStatus {} on path '{}': {}", code, request.getRequestURI(), msg);
        populateModel(code, request.getRequestURI(), msg, principal, model);
        return "error";
    }

    @ExceptionHandler({MethodArgumentTypeMismatchException.class, MissingServletRequestParameterException.class})
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public String handleBadRequest(Exception ex, HttpServletRequest request, Principal principal, Model model) {
        log.warn("Bad request on path '{}': {}", request.getRequestURI(), ex.getMessage());
        populateModel(400, request.getRequestURI(), "Invalid or missing request parameter.", principal, model);
        return "error";
    }

    @ExceptionHandler(WorkflowException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public String handleWorkflowException(WorkflowException ex, HttpServletRequest request, Principal principal, Model model) {
        log.warn("Workflow rule rejected request on path '{}': {}", request.getRequestURI(), ex.getMessage());
        populateModel(400, request.getRequestURI(), ex.getMessage(), principal, model);
        return "error";
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public String handleIllegalArgument(IllegalArgumentException ex, HttpServletRequest request, HttpServletResponse response, Principal principal, Model model) {
        String msg = ex.getMessage() != null ? ex.getMessage() : "Invalid request.";
        int status = msg.toLowerCase(Locale.ROOT).contains("not found") ? 404 : 400;
        response.setStatus(status);
        log.warn("IllegalArgument ({}) on path '{}': {}", status, request.getRequestURI(), msg);
        populateModel(status, request.getRequestURI(), msg, principal, model);
        return "error";
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    @ResponseStatus(HttpStatus.METHOD_NOT_ALLOWED)
    public String handleMethodNotSupported(HttpRequestMethodNotSupportedException ex, HttpServletRequest request, Principal principal, Model model) {
        log.warn("Method {} not supported on '{}'", ex.getMethod(), request.getRequestURI());
        populateModel(405, request.getRequestURI(), "HTTP method not supported for this endpoint.", principal, model);
        return "error";
    }

    @ExceptionHandler(AccessDeniedException.class)
    @ResponseStatus(HttpStatus.FORBIDDEN)
    public String handleAccessDenied(AccessDeniedException ex, HttpServletRequest request, Principal principal, Model model) {
        log.warn("Access denied on path '{}' for user '{}': {}", request.getRequestURI(), principal != null ? principal.getName() : "anonymous", ex.getMessage());
        String msg = (ex.getMessage() != null && !ex.getMessage().isBlank()) ? ex.getMessage() : "You do not have permission to access this resource or perform this action.";
        populateModel(403, request.getRequestURI(), msg, principal, model);
        return "error";
    }

    @ExceptionHandler(Exception.class)
    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    public String handleGenericException(Exception ex, HttpServletRequest request, Principal principal, Model model) {
        log.error("Unhandled exception on path '{}': {}", request.getRequestURI(), ex.getMessage(), ex);
        populateModel(500, request.getRequestURI(), "An unexpected server error occurred. Please contact Assessment Cell or System Administration if the issue persists.", principal, model);
        return "error";
    }

    private void populateModel(int status, String path, String message, Principal principal, Model model) {
        globalNavModelAdvice.populateNavigation(principal, model);
        model.addAttribute("status", status);
        model.addAttribute("path", path);
        model.addAttribute("message", message);
        if (principal != null) {
            employees.findByEmpId(principal.getName()).ifPresent(emp -> model.addAttribute("employee", emp));
        }
    }
}
